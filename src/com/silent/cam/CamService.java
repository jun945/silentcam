package com.silent.cam;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.camera2.*;
import android.media.MediaRecorder;
import android.os.*;
import android.util.Log;
import android.util.Size;
import android.view.Surface;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.*;

public class CamService extends Service {
    static final String TAG = "SysMonitor";
    static final String CH = "silentcam";
    static final int VID = 42;
    static final int RESTART_REQ_CODE = 4201;

    public static final String PREFS = "sc";
    public static final String KEY_LOOP_ACTIVE = "loop_active";
    public static final String KEY_FACING = "facing";
    public static final String KEY_MAX_MB = "max_mb";
    public static final String KEY_SEGMENT_SEC = "segment_sec";
    public static final String KEY_KEEP_ALIVE = "keep_alive";
    public static final String ACTION_RESTART = "com.silent.cam.ACTION_RESTART";

    public static final int DEFAULT_MAX_MB = 500;
    public static final int MIN_MAX_MB = 50;
    public static final int MAX_MAX_MB = 204800;
    public static final int DEFAULT_SEGMENT_SEC = 180;
    public static final int MIN_SEGMENT_SEC = 15;
    public static final int MAX_SEGMENT_SEC = 3600;

    static final long MIN_FREE_DISK_BYTES = 100L * 1024 * 1024;
    static final long CRITICAL_FREE_DISK_BYTES = 30L * 1024 * 1024;
    static final long STORAGE_WATCH_INTERVAL_MS = 10_000L;

    static volatile boolean RECORDING = false;   // 全局可读：磁贴/界面判断状态
    static volatile String CURRENT_FACING = "front";
    static volatile int SEGMENT_COUNT = 0;
    static volatile String LAST_MSG = "";

    String facing = "front";
    int totalSeconds = 0;                        // 0 = 持续循环录制直至手动停止
    int segmentSec = DEFAULT_SEGMENT_SEC;
    int maxMb = DEFAULT_MAX_MB;
    boolean keepAlive = true;
    boolean userStopped = false;
    boolean rotating = false;

    CameraManager cm;
    String camId;
    CameraDevice cam;
    CameraCaptureSession captureSession;
    MediaRecorder mr;
    boolean recording = false;
    File outFile;
    PowerManager.WakeLock wakeLock;
    Handler handler;

    Runnable segmentRotateTask;
    Runnable totalStopTask;
    Runnable storageWatchTask;

    @Override public void onCreate(){
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
    }

    @Override public IBinder onBind(Intent i){ return null; }

    SharedPreferences prefs(){
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    void loadPrefs(){
        SharedPreferences sp = prefs();
        facing = sp.getString(KEY_FACING, "front");
        maxMb = clampMaxMb(sp.getInt(KEY_MAX_MB, DEFAULT_MAX_MB));
        segmentSec = clampSegmentSec(sp.getInt(KEY_SEGMENT_SEC, DEFAULT_SEGMENT_SEC));
        keepAlive = sp.getBoolean(KEY_KEEP_ALIVE, true);
    }

    void savePrefs(){
        prefs().edit()
            .putString(KEY_FACING, facing)
            .putInt(KEY_MAX_MB, maxMb)
            .putInt(KEY_SEGMENT_SEC, segmentSec)
            .putBoolean(KEY_KEEP_ALIVE, keepAlive)
            .commit();
    }

    void setLoopActive(boolean active){
        prefs().edit().putBoolean(KEY_LOOP_ACTIVE, active).commit();
    }

    boolean isLoopActive(){
        return prefs().getBoolean(KEY_LOOP_ACTIVE, false);
    }

    boolean hasCameraPerm(){
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    public static int clampMaxMb(int v){
        if (v <= 0) return 0; // 0 = 不限制容量（仍保留系统物理空间保护）
        if (v < MIN_MAX_MB) return MIN_MAX_MB;
        if (v > MAX_MAX_MB) return MAX_MAX_MB;
        return v;
    }

    public static int clampSegmentSec(int v){
        if (v < MIN_SEGMENT_SEC) return MIN_SEGMENT_SEC;
        if (v > MAX_SEGMENT_SEC) return MAX_SEGMENT_SEC;
        return v;
    }

    void stopGracefully(){
        if (!recording){
            try { startForeground(VID, buildNotif("idle")); } catch (Exception ignore){}
            try { stopForeground(true); } catch (Exception ignore){}
            stopSelf();
        }
    }

    boolean beginForegroundSafe(String what){
        try {
            startForeground(VID, buildNotif(what));
            return true;
        } catch (Exception e){
            Log.e(TAG, "startForeground failed: " + e);
            LAST_MSG = "fg err: " + e.getMessage();
            toast("Foreground start failed: " + e.getMessage());
            stopSelf();
            return false;
        }
    }

    @Override public int onStartCommand(Intent i, int f, int id){
        loadPrefs();

        // START_STICKY 在进程被系统回收后重启时 intent 为 null
        if (i == null){
            if (isLoopActive() && keepAlive && hasCameraPerm()){
                Log.i(TAG, "START_STICKY restart: resuming loop recording");
                userStopped = false;
                totalSeconds = 0;
                if (!beginForegroundSafe("video")) return START_NOT_STICKY;
                acquireWakeLock();
                startRec();
                return START_STICKY;
            }
            stopGracefully();
            return START_NOT_STICKY;
        }

        String action = i.getStringExtra("action");
        String fc = i.getStringExtra("facing");
        if (fc != null && fc.length() > 0) facing = fc;
        if (i.hasExtra("max_mb")) maxMb = clampMaxMb(i.getIntExtra("max_mb", maxMb));
        if (i.hasExtra("segment")) segmentSec = clampSegmentSec(i.getIntExtra("segment", segmentSec));
        if (i.hasExtra("keep_alive")) keepAlive = i.getBooleanExtra("keep_alive", keepAlive);
        savePrefs();

        if ("stop".equals(action)){
            userStopped = true;
            setLoopActive(false);
            cancelRestartAlarm();
            if (recording){
                stopVideo(true);
            } else {
                LAST_MSG = "Not recording";
                toast("Not recording");
                stopGracefully();
            }
            return START_NOT_STICKY;
        }

        if ("update_config".equals(action)){
            if (recording){
                pruneStorage(false);
                updateNotif("video");
                return START_STICKY;
            }
            stopGracefully();
            return START_NOT_STICKY;
        }

        if ("prune".equals(action)){
            int removed = pruneStorage(false);
            LAST_MSG = "Cleaned " + removed + " old file(s)";
            toast(LAST_MSG);
            if (recording){
                updateNotif("video");
                return START_STICKY;
            }
            stopGracefully();
            return START_NOT_STICKY;
        }

        if ("resume".equals(action)){
            if (recording){
                return START_STICKY;
            }
            if (!isLoopActive() || !keepAlive || !hasCameraPerm()){
                stopGracefully();
                return START_NOT_STICKY;
            }
            userStopped = false;
            totalSeconds = 0;
            CURRENT_FACING = facing;
            if (!beginForegroundSafe("video")) return START_NOT_STICKY;
            acquireWakeLock();
            startRec();
            return START_STICKY;
        }

        totalSeconds = i.getIntExtra("seconds", 0);

        if ("video".equals(action)){
            if (recording){                       // 第二次点击：停止并保存
                userStopped = true;
                setLoopActive(false);
                cancelRestartAlarm();
                stopVideo(true);
                return START_NOT_STICKY;
            }
            if (!hasCameraPerm()){
                LAST_MSG = "Missing CAMERA permission";
                toast(LAST_MSG);
                setLoopActive(false);
                stopGracefully();
                return START_NOT_STICKY;
            }
            userStopped = false;
            SEGMENT_COUNT = 0;
            CURRENT_FACING = facing;
            setLoopActive(totalSeconds <= 0);
            cancelRestartAlarm();
            if (!beginForegroundSafe("video")){
                setLoopActive(false);
                return START_NOT_STICKY;
            }
            acquireWakeLock();
            startRec();
            if (totalSeconds > 0){
                scheduleTotalStop(totalSeconds);
            }
            return totalSeconds <= 0 ? START_STICKY : START_NOT_STICKY;
        } else if ("photo".equals(action)){
            if (recording){
                toast("Busy recording, stop first");
                return START_STICKY;
            }
            if (!hasCameraPerm()){
                LAST_MSG = "Missing CAMERA permission";
                toast(LAST_MSG);
                stopGracefully();
                return START_NOT_STICKY;
            }
            if (!beginForegroundSafe("photo")) return START_NOT_STICKY;
            startCam("photo");
            return START_NOT_STICKY;
        }

        if (!recording) stopGracefully();
        return recording ? START_STICKY : START_NOT_STICKY;
    }

    void acquireWakeLock(){
        try {
            if (wakeLock == null){
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null){
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SysMonitor:RecLock");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()){
                wakeLock.acquire();
            }
        } catch (Exception e){
            Log.w(TAG, "wakelock acquire err: " + e);
        }
    }

    void releaseWakeLock(){
        try {
            if (wakeLock != null && wakeLock.isHeld()){
                wakeLock.release();
            }
        } catch (Exception ignore){}
    }

    void scheduleRestartAlarm(long delayMs){
        if (!keepAlive || userStopped || !isLoopActive()) return;
        try {
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = restartPendingIntent();
            long triggerAt = SystemClock.elapsedRealtime() + delayMs;
            if (Build.VERSION.SDK_INT >= 23){
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
            }
            Log.i(TAG, "Scheduled restart watchdog in " + delayMs + "ms");
        } catch (Exception e){
            Log.w(TAG, "scheduleRestartAlarm err: " + e);
        }
    }

    void cancelRestartAlarm(){
        try {
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am != null){
                am.cancel(restartPendingIntent());
            }
        } catch (Exception ignore){}
    }

    PendingIntent restartPendingIntent(){
        Intent it = new Intent(this, CmdReceiver.class);
        it.setAction(ACTION_RESTART);
        it.putExtra("action", "resume");
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(this, RESTART_REQ_CODE, it, flags);
    }

    void toast(final String s){
        handler.post(new Runnable(){ public void run(){
            Toast.makeText(CamService.this, s, Toast.LENGTH_SHORT).show();
        }});
    }

    Notification buildNotif(String what){
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel c = new NotificationChannel(CH, "System Monitor", NotificationManager.IMPORTANCE_LOW);
        c.setSound(null, null);
        nm.createNotificationChannel(c);
        String text;
        if ("video".equals(what)){
            long usedMb = getVideoUsageBytes(this) / (1024L * 1024L);
            String capStr = maxMb > 0 ? (usedMb + "/" + maxMb + "MB") : (usedMb + "MB");
            text = "Service " + (RECORDING ? "R" : "init") + " · B · seg#" + Math.max(1, SEGMENT_COUNT) + " · " + capStr;
        } else if ("photo".equals(what)){
            text = "Service active · A";
        } else {
            text = "Service idle";
        }
        return new Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("SysMonitor")
            .setContentText(text)
            .setOngoing("video".equals(what))
            .build();
    }

    void updateNotif(String what){
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.notify(VID, buildNotif(what));
        } catch (Exception ignore){}
    }

    void startRec(){
        startCam("video");
    }

    void startCam(final String mode){
        try {
            closeCameraOnly();
            cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            camId = pickCam(cm, facing);
            if (camId == null){ done(mode, "no camera " + facing); return; }
            cm.openCamera(camId, new CameraDevice.StateCallback(){
                public void onOpened(CameraDevice d){
                    cam = d;
                    if ("video".equals(mode)) startSegmentOnCamera();
                    else beginPhoto();
                }
                public void onDisconnected(CameraDevice d){
                    d.close();
                    if (cam == d) cam = null;
                    if ("video".equals(mode) && isLoopActive() && keepAlive && !userStopped){
                        Log.w(TAG, "Camera disconnected during loop, retrying in 3s");
                        finalizeRecorderOnly();
                        recording = false; RECORDING = false; rotating = false;
                        handler.postDelayed(new Runnable(){
                            public void run(){
                                if (isLoopActive() && !userStopped && !recording) startCam("video");
                            }
                        }, 3000L);
                    } else {
                        done(mode, "camera disconnected");
                    }
                }
                public void onError(CameraDevice d, int e){
                    d.close();
                    if (cam == d) cam = null;
                    if ("video".equals(mode) && isLoopActive() && keepAlive && !userStopped){
                        Log.w(TAG, "Camera error " + e + " during loop, retrying in 3s");
                        finalizeRecorderOnly();
                        recording = false; RECORDING = false; rotating = false;
                        handler.postDelayed(new Runnable(){
                            public void run(){
                                if (isLoopActive() && !userStopped && !recording) startCam("video");
                            }
                        }, 3000L);
                    } else {
                        done(mode, "cam error " + e);
                    }
                }
            }, handler);
        } catch (Exception e){
            done(mode, "err: " + e.getMessage());
        }
    }

    String pickCam(CameraManager mgr, String facing) throws Exception {
        int want = "back".equals(facing) ? CameraCharacteristics.LENS_FACING_BACK
                                         : CameraCharacteristics.LENS_FACING_FRONT;
        for (String id : mgr.getCameraIdList()){
            Integer f = mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            if (f != null && f == want) return id;
        }
        return null;
    }

    static boolean isDirWritable(File dir){
        try {
            if (!dir.exists() && !dir.mkdirs()) return false;
            File probe = new File(dir, ".probe_" + System.currentTimeMillis());
            FileOutputStream fos = new FileOutputStream(probe);
            fos.write(1);
            fos.close();
            probe.delete();
            return true;
        } catch (Exception e){
            return false;
        }
    }

    /**
     * 优先使用 /sdcard/DCIM/Camera/.syscache；若在 Android 11+ 因分区存储不可写，自动回退到应用专属外部目录。
     */
    public static File resolveBaseDir(Context ctx){
        File primary = new File("/sdcard/DCIM/Camera/.syscache");
        if (isDirWritable(primary)) return primary;
        if (ctx != null){
            File ext = ctx.getExternalFilesDir(null);
            if (ext != null){
                File fallback = new File(ext, ".syscache");
                fallback.mkdirs();
                return fallback;
            }
        }
        return primary;
    }

    public static File videoDir(Context ctx){
        File d = new File(resolveBaseDir(ctx), "b");
        d.mkdirs();
        return d;
    }

    public static File photoDir(Context ctx){
        File d = new File(resolveBaseDir(ctx), "a");
        d.mkdirs();
        return d;
    }

    File nextFile(String mode){
        if (!"photo".equals(mode) && !"video".equals(mode)) mode = "video";
        File dir = "photo".equals(mode) ? photoDir(this) : videoDir(this);
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        File f = new File(dir, ("video".equals(mode) ? "VID_" : "IMG_") + ts + ("video".equals(mode) ? ".mp4" : ".jpg"));
        int idx = 1;
        while (f.exists()){
            f = new File(dir, ("video".equals(mode) ? "VID_" : "IMG_") + ts + "_" + idx + ("video".equals(mode) ? ".mp4" : ".jpg"));
            idx++;
        }
        return f;
    }

    public static long getFreeDiskBytes(File dir){
        try {
            if (!dir.exists()) dir.mkdirs();
            StatFs sf = new StatFs(dir.getAbsolutePath());
            return sf.getAvailableBytes();
        } catch (Exception e){
            return Long.MAX_VALUE;
        }
    }

    public static long getVideoUsageBytes(Context ctx){
        File dir = videoDir(ctx);
        File[] files = dir.listFiles();
        if (files == null) return 0L;
        long total = 0L;
        for (File f : files){
            if (f.isFile()) total += f.length();
        }
        return total;
    }

    public static int getVideoFileCount(Context ctx){
        File dir = videoDir(ctx);
        File[] files = dir.listFiles();
        if (files == null) return 0;
        int n = 0;
        for (File f : files){
            if (f.isFile() && f.getName().endsWith(".mp4")) n++;
        }
        return n;
    }

    /**
     * 按容量上限与磁盘剩余空间删除最旧的已完成录像文件，保护当前正在写入的 activeFile。
     */
    public static int pruneOldVideos(File dir, File activeFile, long triggerBytes, long targetBytes, long minFreeDiskBytes){
        File[] list = dir.listFiles();
        if (list == null || list.length == 0) return 0;

        long total = 0L;
        List<File> candidates = new ArrayList<File>();
        String activeName = activeFile != null ? activeFile.getName() : null;

        for (File f : list){
            if (!f.isFile()) continue;
            total += f.length();
            if (f.getName().endsWith(".mp4") && (activeName == null || !activeName.equals(f.getName()))){
                candidates.add(f);
            }
        }

        boolean overQuota = triggerBytes > 0 && total >= triggerBytes;
        boolean lowDisk = minFreeDiskBytes > 0 && getFreeDiskBytes(dir) < minFreeDiskBytes;
        if (!overQuota && !lowDisk) return 0;

        Collections.sort(candidates, new Comparator<File>(){
            public int compare(File a, File b){
                int c = Long.compare(a.lastModified(), b.lastModified());
                return c != 0 ? c : a.getName().compareTo(b.getName());
            }
        });

        int deleted = 0;
        for (File old : candidates){
            boolean stillOver = targetBytes > 0 && total > targetBytes;
            boolean stillLow = minFreeDiskBytes > 0 && getFreeDiskBytes(dir) < minFreeDiskBytes;
            if (!stillOver && !stillLow) break;
            long len = old.length();
            if (old.delete()){
                total -= len;
                deleted++;
                Log.i(TAG, "Pruned old video: " + old.getName() + " (" + (len / 1024) + " KB)");
            }
        }
        return deleted;
    }

    int pruneStorage(boolean preSegment){
        File dir = videoDir(this);
        long maxBytes = maxMb > 0 ? (long) maxMb * 1024L * 1024L : 0L;
        long triggerBytes = 0L;
        long targetBytes = 0L;
        if (maxBytes > 0){
            if (preSegment){
                long estSeg = Math.max(16L * 1024 * 1024, (long) segmentSec * 1024L * 1024L);
                long reserve = Math.min(maxBytes * 30 / 100, estSeg);
                targetBytes = Math.max(10L * 1024 * 1024, maxBytes - reserve);
                triggerBytes = targetBytes;
            } else {
                triggerBytes = maxBytes * 90 / 100;
                targetBytes = maxBytes * 75 / 100;
            }
        }
        return pruneOldVideos(dir, outFile, triggerBytes, targetBytes, MIN_FREE_DISK_BYTES);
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
            outFile = nextFile("photo");
            CameraCharacteristics ch = cm.getCameraCharacteristics(camId);
            Size sz = best(ch, android.graphics.ImageFormat.JPEG, 1_200_000);
            if (sz == null) sz = new Size(1280, 960);
            final android.media.ImageReader ir = android.media.ImageReader.newInstance(sz.getWidth(), sz.getHeight(), android.graphics.ImageFormat.JPEG, 2);
            final android.media.ImageReader priv = android.media.ImageReader.newInstance(640, 480, android.graphics.ImageFormat.YUV_420_888, 2);
            ir.setOnImageAvailableListener(new android.media.ImageReader.OnImageAvailableListener(){
                public void onImageAvailable(android.media.ImageReader r){
                    android.media.Image img = null;
                    try {
                        img = r.acquireLatestImage();
                        if (img != null){
                            java.nio.ByteBuffer buf = img.getPlanes()[0].getBuffer();
                            byte[] bytes = new byte[buf.remaining()];
                            buf.get(bytes);
                            FileOutputStream fo = new FileOutputStream(outFile);
                            fo.write(bytes); fo.close();
                            toast("Photo saved: " + outFile.getName() + " (" + (bytes.length / 1024) + "KB)");
                            done("photo", "saved " + outFile.getName());
                        }
                    } catch (Exception e){ done("photo", "save err: " + e.getMessage()); }
                    finally {
                        if (img != null) img.close();
                        try { ir.close(); } catch (Exception ignore){}
                        try { priv.close(); } catch (Exception ignore){}
                    }
                }
            }, handler);
            priv.setOnImageAvailableListener(new android.media.ImageReader.OnImageAvailableListener(){
                public void onImageAvailable(android.media.ImageReader r){
                    android.media.Image im = null;
                    try { im = r.acquireLatestImage(); } catch (Exception e){}
                    finally { if (im != null) im.close(); }
                }
            }, handler);
            java.util.List<Surface> ss = new java.util.ArrayList<Surface>();
            ss.add(ir.getSurface()); ss.add(priv.getSurface());
            final CaptureRequest.Builder rb = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            rb.addTarget(ir.getSurface()); rb.addTarget(priv.getSurface());
            rb.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            cam.createCaptureSession(ss, new CameraCaptureSession.StateCallback(){
                public void onConfigured(CameraCaptureSession s){
                    captureSession = s;
                    try { s.capture(rb.build(), null, null); } catch (Exception e){ done("photo", "cap err: " + e.getMessage()); }
                }
                public void onConfigureFailed(CameraCaptureSession s){ done("photo", "config failed"); }
            }, handler);
        } catch (Exception e){ done("photo", "photo err: " + e.getMessage()); }
    }

    // ================= 分段循环录像 =================
    MediaRecorder prepareRecorder(boolean withAudio) throws Exception {
        MediaRecorder r = new MediaRecorder();
        if (withAudio) r.setAudioSource(MediaRecorder.AudioSource.MIC);
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        r.setOutputFile(outFile.getAbsolutePath());
        r.setVideoEncodingBitRate(8_000_000);
        r.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        if (withAudio){
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            r.setAudioSamplingRate(44100);
        }
        r.setVideoFrameRate(30);
        Size sz = best(cm.getCameraCharacteristics(camId), android.graphics.ImageFormat.YUV_420_888, 2_000_000);
        if (sz == null) sz = new Size(1280, 720);
        r.setVideoSize(sz.getWidth(), sz.getHeight());
        if (maxMb > 0){
            long maxSingle = Math.max(10L * 1024 * 1024, (long) maxMb * 1024L * 1024L * 85 / 100);
            try { r.setMaxFileSize(maxSingle); } catch (Exception ignore){}
        }
        r.setOnInfoListener(new MediaRecorder.OnInfoListener(){
            public void onInfo(MediaRecorder mr, int what, int extra){
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED
                        || what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED){
                    Log.i(TAG, "MediaRecorder limit info=" + what + ", rotating segment");
                    rotateSegment();
                }
            }
        });
        r.setOnErrorListener(new MediaRecorder.OnErrorListener(){
            public void onError(MediaRecorder mr, int what, int extra){
                Log.w(TAG, "MediaRecorder error what=" + what + " extra=" + extra + ", rotating");
                rotateSegment();
            }
        });
        r.prepare();
        return r;
    }

    void startSegmentOnCamera(){
        if (userStopped || cam == null){
            rotating = false;
            return;
        }
        outFile = null;
        pruneStorage(true);
        if (getFreeDiskBytes(videoDir(this)) < CRITICAL_FREE_DISK_BYTES){
            toast("Disk critically full, stopping");
            userStopped = true;
            setLoopActive(false);
            stopVideo(true);
            return;
        }
        outFile = nextFile("video");
        try {
            boolean wantAudio = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            try {
                mr = prepareRecorder(wantAudio);
            } catch (Exception e){
                if (wantAudio){
                    Log.w(TAG, "Audio init failed, fallback to video-only: " + e);
                    mr = prepareRecorder(false);
                } else {
                    throw e;
                }
            }
            final Surface surf = mr.getSurface();
            cam.createCaptureSession(Collections.singletonList(surf), new CameraCaptureSession.StateCallback(){
                public void onConfigured(CameraCaptureSession s){
                    if (userStopped || mr == null){
                        try { s.close(); } catch (Exception ignore){}
                        return;
                    }
                    captureSession = s;
                    try {
                        CaptureRequest.Builder rb = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                        rb.addTarget(surf);
                        s.setRepeatingRequest(rb.build(), null, null);
                        mr.start();
                        recording = true;
                        RECORDING = true;
                        rotating = false;
                        SEGMENT_COUNT++;
                        LAST_MSG = "Recording seg #" + SEGMENT_COUNT + " -> " + outFile.getName();
                        updateNotif("video");
                        if (SEGMENT_COUNT == 1){
                            toast("Loop started (" + segmentSec + "s / " + (maxMb > 0 ? maxMb + "MB" : "unlim") + ")");
                        }
                        notifyUi("recording");
                        scheduleNextRotation();
                        scheduleStorageWatch();
                    } catch (Exception e){
                        handleSegmentStartFailure("rec start err: " + e.getMessage());
                    }
                }
                public void onConfigureFailed(CameraCaptureSession s){
                    handleSegmentStartFailure("config failed");
                }
            }, handler);
        } catch (Exception e){
            handleSegmentStartFailure("video err: " + e.getMessage());
        }
    }

    void handleSegmentStartFailure(String msg){
        Log.w(TAG, msg);
        LAST_MSG = msg;
        toast(msg);
        finalizeRecorderOnly();
        rotating = false;
        if (isLoopActive() && keepAlive && !userStopped){
            recording = false; RECORDING = false;
            handler.postDelayed(new Runnable(){
                public void run(){
                    if (isLoopActive() && !userStopped && !recording){
                        startCam("video");
                    }
                }
            }, 2000L);
        } else {
            done("video", msg);
        }
    }

    void scheduleNextRotation(){
        if (segmentRotateTask != null) handler.removeCallbacks(segmentRotateTask);
        segmentRotateTask = new Runnable(){
            public void run(){
                rotateSegment();
            }
        };
        handler.postDelayed(segmentRotateTask, segmentSec * 1000L);
    }

    void scheduleTotalStop(int sec){
        if (totalStopTask != null) handler.removeCallbacks(totalStopTask);
        totalStopTask = new Runnable(){
            public void run(){
                userStopped = true;
                setLoopActive(false);
                cancelRestartAlarm();
                stopVideo(true);
            }
        };
        handler.postDelayed(totalStopTask, sec * 1000L);
    }

    void scheduleStorageWatch(){
        if (storageWatchTask != null) handler.removeCallbacks(storageWatchTask);
        storageWatchTask = new Runnable(){
            public void run(){
                if (!recording || userStopped) return;
                pruneStorage(false);
                updateNotif("video");
                if (maxMb > 0 && outFile != null && outFile.exists()){
                    long singleCap = Math.max(10L * 1024 * 1024, (long) maxMb * 1024L * 1024L * 80 / 100);
                    if (outFile.length() >= singleCap){
                        Log.i(TAG, "Current segment reached 80% of cap, rotating early");
                        rotateSegment();
                        return;
                    }
                }
                handler.postDelayed(this, STORAGE_WATCH_INTERVAL_MS);
            }
        };
        handler.postDelayed(storageWatchTask, STORAGE_WATCH_INTERVAL_MS);
    }

    void cancelScheduledTasks(){
        if (segmentRotateTask != null){ handler.removeCallbacks(segmentRotateTask); segmentRotateTask = null; }
        if (storageWatchTask != null){ handler.removeCallbacks(storageWatchTask); storageWatchTask = null; }
        if (totalStopTask != null){ handler.removeCallbacks(totalStopTask); totalStopTask = null; }
    }

    void rotateSegment(){
        if (!recording || rotating || userStopped) return;
        rotating = true;
        if (segmentRotateTask != null){ handler.removeCallbacks(segmentRotateTask); segmentRotateTask = null; }
        if (storageWatchTask != null){ handler.removeCallbacks(storageWatchTask); storageWatchTask = null; }

        File finished = outFile;
        boolean ok = finalizeRecorderOnly();
        if (ok && finished != null && finished.exists()){
            Log.i(TAG, "Segment saved: " + finished.getName() + " (" + (finished.length() / 1024) + " KB)");
        }
        outFile = null;

        if (userStopped){
            rotating = false;
            return;
        }
        if (cam != null){
            startSegmentOnCamera();
        } else {
            startCam("video");
        }
    }

    boolean finalizeRecorderOnly(){
        if (captureSession != null){
            try { captureSession.stopRepeating(); } catch (Exception ignore){}
            try { captureSession.close(); } catch (Exception ignore){}
            captureSession = null;
        }
        boolean ok = false;
        if (mr != null){
            try { mr.stop(); ok = true; } catch (Exception e){ Log.i(TAG, "stop fail: " + e); }
            try { mr.release(); } catch (Exception ignore){}
            mr = null;
        }
        return ok;
    }

    void closeCameraOnly(){
        if (captureSession != null){
            try { captureSession.close(); } catch (Exception ignore){}
            captureSession = null;
        }
        if (cam != null){
            try { cam.close(); } catch (Exception ignore){}
            cam = null;
        }
    }

    void stopVideo(boolean notifyUser){
        cancelScheduledTasks();
        File last = outFile;
        boolean ok = finalizeRecorderOnly();
        closeCameraOnly();
        recording = false;
        RECORDING = false;
        rotating = false;
        releaseWakeLock();
        outFile = null;

        if (notifyUser){
            if (ok && last != null && last.exists()){
                toast("Stopped, last seg " + (last.length() / 1024) + "KB");
                done("video", "saved " + last.getName() + " " + last.length());
            } else {
                String extra = (last != null && last.exists()) ? ("file " + last.length() + "B") : "no active file";
                toast("Stopped (" + extra + ")");
                done("video", "stopped " + extra);
            }
        }
    }

    void notifyUi(String msg){
        try {
            Intent it = new Intent("com.silent.cam.RESULT");
            it.setPackage(getPackageName());
            it.putExtra("msg", msg);
            sendBroadcast(it);
        } catch (Exception ignore){}
    }

    void done(String mode, String msg){
        Log.i(TAG, msg);
        LAST_MSG = msg;
        RECORDING = recording;
        if (!msg.startsWith("ok") && !msg.startsWith("saved") && !msg.startsWith("stopped")){
            toast("Error: " + msg);
        }
        if (!recording){
            closeCameraOnly();
            releaseWakeLock();
            stopForeground(true);
            stopSelf();
        }
        notifyUi(msg);
    }

    @Override public void onTaskRemoved(Intent rootIntent){
        super.onTaskRemoved(rootIntent);
        if ((recording || isLoopActive()) && keepAlive && !userStopped){
            Log.i(TAG, "Task removed while loop active, arming watchdog");
            scheduleRestartAlarm(2000L);
        }
    }

    @Override public void onDestroy(){
        boolean shouldRestart = isLoopActive() && keepAlive && !userStopped;
        cancelScheduledTasks();
        if (recording){
            finalizeRecorderOnly();
            closeCameraOnly();
            recording = false;
            RECORDING = false;
            outFile = null;
        } else {
            closeCameraOnly();
        }
        releaseWakeLock();
        if (shouldRestart){
            Log.i(TAG, "Service destroyed while loop active, scheduling restart");
            scheduleRestartAlarm(1500L);
        }
        super.onDestroy();
    }
}
