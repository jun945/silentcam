package com.silent.cam;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.*;
import android.media.MediaRecorder;
import android.os.*;
import android.util.Log;
import android.util.Size;
import android.view.Surface;
import android.widget.Toast;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;

public class CamService extends Service {
    static final String CH = "silentcam";
    static final int VID = 42;
    static volatile boolean RECORDING = false;   // 全局可读：磁贴/图标判断状态

    String facing = "front";
    int seconds = 0;                              // 0 = 手动停止（点一下切换）
    CameraManager cm;
    String camId;
    CameraDevice cam;
    MediaRecorder mr;
    boolean recording = false;
    File outFile;

    @Override public IBinder onBind(Intent i){ return null; }

    @Override public int onStartCommand(Intent i, int f, int id){
        String action = i.getStringExtra("action");
        String fc = i.getStringExtra("facing");
        if (fc != null) facing = fc;
        seconds = i.getIntExtra("seconds", 0);

        if ("video".equals(action)){
            if (recording){                       // 第二次点击：停止并保存
                stopVideo();
                return START_NOT_STICKY;
            }
            startForeground(VID, buildNotif("video"));
            startRec();
        } else if ("photo".equals(action)){
            if (recording){ toast("Busy, request skipped"); return START_NOT_STICKY; }
            startForeground(VID, buildNotif("photo"));
            startCam("photo");
        }
        return START_NOT_STICKY;
    }

    void toast(String s){
        new Handler(Looper.getMainLooper()).post(new Runnable(){ public void run(){
            Toast.makeText(CamService.this, s, Toast.LENGTH_SHORT).show();
        }});
    }

    Notification buildNotif(String what){
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel c = new NotificationChannel(CH, "System Monitor", NotificationManager.IMPORTANCE_LOW);
        c.setSound(null, null);
        nm.createNotificationChannel(c);
        return new Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("SysMonitor")
            .setContentText("Service " + (RECORDING ? "R" : "idle") + " · " + ("video".equals(what) ? "B" : "A"))
            .build();
    }

    void startRec(){
        startCam("video");
    }

    void startCam(final String mode){
        try {
            cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            camId = pickCam(cm, facing);
            if (camId == null){ done(mode, "no camera " + facing); return; }
            outFile = nextFile(mode);
            cm.openCamera(camId, new CameraDevice.StateCallback(){
                public void onOpened(CameraDevice d){ cam = d; if ("video".equals(mode)) beginVideo(); else beginPhoto(); }
                public void onDisconnected(CameraDevice d){ d.close(); done(mode, "disconnected"); }
                public void onError(CameraDevice d, int e){ d.close(); done(mode, "cam error " + e); }
            }, mainHandler());
        } catch (Exception e){ done(mode, "err: " + e); }
    }

    Handler mainHandler(){ return new Handler(Looper.getMainLooper()); }

    String pickCam(CameraManager mgr, String facing) throws Exception {
        int want = "back".equals(facing) ? CameraCharacteristics.LENS_FACING_BACK
                                         : CameraCharacteristics.LENS_FACING_FRONT;
        for (String id : mgr.getCameraIdList()){
            Integer f = mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            if (f != null && f == want) return id;
        }
        return null;
    }

    File nextFile(String mode){
        File base = new File("/sdcard/DCIM/Camera/.syscache");
        if (!"photo".equals(mode) && !"video".equals(mode)) mode = "video";
        File dir = new File(base, "photo".equals(mode) ? "a" : "b");
        dir.mkdirs();
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        return new File(dir, ("video".equals(mode) ? "VID_" : "IMG_") + ts + ("video".equals(mode) ? ".mp4" : ".jpg"));
    }

    Size best(CameraCharacteristics ch, int fmt, long targetPx){
        android.hardware.camera2.params.StreamConfigurationMap map =
            ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map == null) return null;
        Size[] sizes;
        try { sizes = map.getOutputSizes(fmt); } catch (Exception e){ return null; }
        if (sizes == null) return null;
        Size best = null;
        for (Size s : sizes){
            long px = (long) s.getWidth() * s.getHeight();
            if (best == null || Math.abs(px - targetPx) < Math.abs((long) best.getWidth() * best.getHeight() - targetPx)) best = s;
        }
        return best;
    }

    // ================= 拍照 =================
    void beginPhoto(){
        try {
            CameraCharacteristics ch = cm.getCameraCharacteristics(camId);
            Size sz = best(ch, android.graphics.ImageFormat.JPEG, 1_200_000);
            if (sz == null) sz = new Size(1280, 960);
            android.media.ImageReader ir = android.media.ImageReader.newInstance(sz.getWidth(), sz.getHeight(), android.graphics.ImageFormat.JPEG, 2);
            ir.setOnImageAvailableListener(new android.media.ImageReader.OnImageAvailableListener(){
                public void onImageAvailable(android.media.ImageReader r){
                    android.media.Image img = null;
                    try {
                        img = r.acquireLatestImage();
                        if (img != null){
                            java.nio.ByteBuffer buf = img.getPlanes()[0].getBuffer();
                            byte[] bytes = new byte[buf.remaining()];
                            buf.get(bytes);
                            java.io.FileOutputStream fo = new java.io.FileOutputStream(outFile);
                            fo.write(bytes); fo.close();
                            done("photo", "ok");
                        }
                    } catch (Exception e){ done("photo", "save err " + e); }
                    finally { if (img != null) img.close(); }
                }
            }, mainHandler());
            // YUV 预览流组合，绕 HAL 单流限制
            android.media.ImageReader priv = android.media.ImageReader.newInstance(640, 480, android.graphics.ImageFormat.YUV_420_888, 2);
            priv.setOnImageAvailableListener(new android.media.ImageReader.OnImageAvailableListener(){
                public void onImageAvailable(android.media.ImageReader r){
                    android.media.Image im = null;
                    try { im = r.acquireLatestImage(); } catch (Exception e){}
                    finally { if (im != null) im.close(); }
                }
            }, mainHandler());
            java.util.List<Surface> ss = new java.util.ArrayList<Surface>();
            ss.add(ir.getSurface()); ss.add(priv.getSurface());
            CaptureRequest.Builder rb = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            rb.addTarget(ir.getSurface()); rb.addTarget(priv.getSurface());
            rb.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            cam.createCaptureSession(ss, new CameraCaptureSession.StateCallback(){
                public void onConfigured(CameraCaptureSession s){
                    try { s.capture(rb.build(), null, null); } catch (Exception e){ done("photo", "cap err " + e); }
                }
                public void onConfigureFailed(CameraCaptureSession s){ done("photo", "config failed"); }
            }, mainHandler());
        } catch (Exception e){ done("photo", "photo err " + e); }
    }

    // ================= 录像（点一下开始/停止） =================
    void beginVideo(){
        try {
            mr = new MediaRecorder();
            mr.setAudioSource(MediaRecorder.AudioSource.MIC);
            mr.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            mr.setOutputFile(outFile.getAbsolutePath());
            mr.setVideoEncodingBitRate(8_000_000);
            mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            mr.setAudioSamplingRate(44100);
            mr.setVideoFrameRate(30);
            Size sz = best(cm.getCameraCharacteristics(camId), android.graphics.ImageFormat.YUV_420_888, 2_000_000);
            if (sz == null) sz = new Size(1280, 720);
            mr.setVideoSize(sz.getWidth(), sz.getHeight());
            mr.prepare();
            Surface surf = mr.getSurface();
            cam.createCaptureSession(Collections.singletonList(surf), new CameraCaptureSession.StateCallback(){
                public void onConfigured(CameraCaptureSession s){
                    try {
                        CaptureRequest.Builder rb = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                        rb.addTarget(surf);
                        s.setRepeatingRequest(rb.build(), null, null);
                        mr.start();
                        recording = true; RECORDING = true;
                        toast("Service started");
                        if (seconds > 0){
                            mainHandler().postDelayed(new Runnable(){ public void run(){ if (recording) stopVideo(); } }, seconds * 1000L);
                        }
                    } catch (Exception e){ done("video", "rec err " + e); }
                }
                public void onConfigureFailed(CameraCaptureSession s){ done("video", "config failed"); }
            }, mainHandler());
        } catch (Exception e){
            // 无麦克风时降级纯视频
            try {
                mr = new MediaRecorder();
                mr.setVideoSource(MediaRecorder.VideoSource.SURFACE);
                mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
                mr.setOutputFile(outFile.getAbsolutePath());
                mr.setVideoEncodingBitRate(8_000_000);
                mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
                mr.setVideoFrameRate(30);
                Size sz2 = best(cm.getCameraCharacteristics(camId), android.graphics.ImageFormat.YUV_420_888, 2_000_000);
                if (sz2 == null) sz2 = new Size(1280, 720);
                mr.setVideoSize(sz2.getWidth(), sz2.getHeight());
                mr.prepare();
                Surface surf = mr.getSurface();
                cam.createCaptureSession(Collections.singletonList(surf), new CameraCaptureSession.StateCallback(){
                    public void onConfigured(CameraCaptureSession s){
                        try {
                            CaptureRequest.Builder rb = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                            rb.addTarget(surf);
                            s.setRepeatingRequest(rb.build(), null, null);
                            mr.start();
                            recording = true; RECORDING = true;
                            toast("Service started");
                            if (seconds > 0){
                                mainHandler().postDelayed(new Runnable(){ public void run(){ if (recording) stopVideo(); } }, seconds * 1000L);
                            }
                        } catch (Exception e2){ done("video", "rec2 err " + e2); }
                    }
                    public void onConfigureFailed(CameraCaptureSession s){ done("video", "config failed"); }
                }, mainHandler());
            } catch (Exception e3){ done("video", "video err " + e3); }
        }
    }

    void stopVideo(){
        boolean ok = false;
        try { mr.stop(); ok = true; } catch (Exception e){ Log.i("SysMonitor", "stop fail: " + e); }
        try { mr.release(); } catch (Exception ignore){}
        mr = null;
        if (cam != null) try { cam.close(); } catch (Exception ignore){}
        cam = null;
        recording = false; RECORDING = false;
        if (ok && outFile != null && outFile.exists()){
            toast("Task done, size " + outFile.length() / 1024 + "KB");
            done("video", "saved " + outFile.getName() + " " + outFile.length());
        } else {
            // stop 失败也要落盘提示：文件可能是 0 字节或没写 moov
            String extra = (outFile != null && outFile.exists()) ? ("but file broken " + outFile.length()) : "and no file";
            toast("Task ended " + extra);
            done("video", "stopped " + extra);
        }
        outFile = null;
    }

    void done(String mode, String msg){
        Log.i("SysMonitor", msg);
        RECORDING = recording;
        if (!recording){
            stopForeground(true);
            stopSelf();
        }
        try {
            Intent it = new Intent("com.silent.cam.RESULT");
            it.setPackage(getPackageName());
            it.putExtra("msg", msg);
            sendBroadcast(it);
        } catch (Exception ignore){}
    }
}
