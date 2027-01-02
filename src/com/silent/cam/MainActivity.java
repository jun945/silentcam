package com.silent.cam;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    static final int REQ_PERMS = 1001;

    TextView statusView;
    EditText maxMbInput;
    EditText segSecInput;
    CheckBox keepAliveBox;
    Button permBtn;
    boolean askedPermsOnce = false;

    final BroadcastReceiver resultReceiver = new BroadcastReceiver(){
        @Override public void onReceive(Context c, Intent i){
            refreshStatus();
        }
    };

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        SharedPreferences sp = getSharedPreferences(CamService.PREFS, MODE_PRIVATE);

        ScrollView sv = new ScrollView(this);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int pad = 28;
        l.setPadding(pad, pad, pad, pad);

        statusView = new TextView(this);
        statusView.setTextSize(14f);
        l.addView(statusView);

        permBtn = new Button(this);
        permBtn.setText("Grant Permissions / App Settings");
        permBtn.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                String[] missing = getMissingPermissions();
                if (missing.length > 0 && (!askedPermsOnce || shouldShowAnyRationale(missing))){
                    askedPermsOnce = true;
                    requestPermissions(missing, REQ_PERMS);
                } else {
                    openAppSettings();
                }
            }
        });
        l.addView(permBtn);

        l.addView(mk("Check A1 (Front Photo)", "photo", "front", sp));
        l.addView(mk("Check A2 (Back Photo)", "photo", "back", sp));
        l.addView(mk("Sync B1 (Front Loop)", "video", "front", sp));
        l.addView(mk("Sync B2 (Back Loop)", "video", "back", sp));

        Button stopBtn = new Button(this);
        stopBtn.setText("Stop Recording");
        stopBtn.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                if (!CamService.RECORDING){
                    Toast.makeText(MainActivity.this, "Not recording", Toast.LENGTH_SHORT).show();
                    refreshStatus();
                    return;
                }
                sendSvcAction("stop", null);
                statusView.postDelayed(new Runnable(){ public void run(){ refreshStatus(); } }, 500L);
            }
        });
        l.addView(stopBtn);

        TextView capLabel = new TextView(this);
        capLabel.setText("\nStorage Cap (MB, 0 = unlimited, min 50):");
        l.addView(capLabel);

        maxMbInput = new EditText(this);
        maxMbInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        maxMbInput.setText(String.valueOf(sp.getInt(CamService.KEY_MAX_MB, CamService.DEFAULT_MAX_MB)));
        l.addView(maxMbInput);

        TextView segLabel = new TextView(this);
        segLabel.setText("Segment Duration (sec, 15 - 3600):");
        l.addView(segLabel);

        segSecInput = new EditText(this);
        segSecInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        segSecInput.setText(String.valueOf(sp.getInt(CamService.KEY_SEGMENT_SEC, CamService.DEFAULT_SEGMENT_SEC)));
        l.addView(segSecInput);

        keepAliveBox = new CheckBox(this);
        keepAliveBox.setText("Auto-resume loop if killed in background");
        keepAliveBox.setChecked(sp.getBoolean(CamService.KEY_KEEP_ALIVE, true));
        l.addView(keepAliveBox);

        Button saveBtn = new Button(this);
        saveBtn.setText("Save Settings");
        saveBtn.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                saveSettings(sp, true);
                refreshStatus();
            }
        });
        l.addView(saveBtn);

        Button cleanBtn = new Button(this);
        cleanBtn.setText("Prune Old Files Now");
        cleanBtn.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                saveSettings(sp, false);
                sendSvcAction("prune", null);
                statusView.postDelayed(new Runnable(){ public void run(){ refreshStatus(); } }, 500L);
            }
        });
        l.addView(cleanBtn);

        sv.addView(l);
        setContentView(sv);

        String[] missing = getMissingPermissions();
        if (missing.length > 0){
            askedPermsOnce = true;
            requestPermissions(missing, REQ_PERMS);
        }
        refreshStatus();
    }

    @Override protected void onResume(){
        super.onResume();
        IntentFilter f = new IntentFilter("com.silent.cam.RESULT");
        if (Build.VERSION.SDK_INT >= 33){
            registerReceiver(resultReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(resultReceiver, f);
        }
        refreshStatus();
    }

    @Override protected void onPause(){
        super.onPause();
        try { unregisterReceiver(resultReceiver); } catch (Exception ignore){}
    }

    String[] getMissingPermissions(){
        List<String> need = new ArrayList<String>();
        String[] base = new String[]{
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
            Manifest.permission.READ_EXTERNAL_STORAGE
        };
        for (String p : base){
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED){
                need.add(p);
            }
        }
        if (Build.VERSION.SDK_INT >= 33){
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED){
                need.add(Manifest.permission.POST_NOTIFICATIONS);
            }
        }
        return need.toArray(new String[0]);
    }

    boolean shouldShowAnyRationale(String[] perms){
        for (String p : perms){
            if (shouldShowRequestPermissionRationale(p)) return true;
        }
        return false;
    }

    boolean hasCameraPerm(){
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    void openAppSettings(){
        Intent it = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        it.setData(Uri.fromParts("package", getPackageName(), null));
        startActivity(it);
    }

    @Override public void onRequestPermissionsResult(int reqCode, String[] perms, int[] results){
        super.onRequestPermissionsResult(reqCode, perms, results);
        if (reqCode == REQ_PERMS){
            if (hasCameraPerm()){
                Toast.makeText(this, "Permissions updated", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "CAMERA permission required (tap Grant or Settings)", Toast.LENGTH_LONG).show();
            }
            refreshStatus();
        }
    }

    void refreshStatus(){
        SharedPreferences sp = getSharedPreferences(CamService.PREFS, MODE_PRIVATE);
        int cap = sp.getInt(CamService.KEY_MAX_MB, CamService.DEFAULT_MAX_MB);
        int seg = sp.getInt(CamService.KEY_SEGMENT_SEC, CamService.DEFAULT_SEGMENT_SEC);
        long usedMb = CamService.getVideoUsageBytes(this) / (1024L * 1024L);
        int count = CamService.getVideoFileCount(this);
        long freeMb = CamService.getFreeDiskBytes(CamService.videoDir(this)) / (1024L * 1024L);
        String state = CamService.RECORDING
            ? ("Recording (" + CamService.CURRENT_FACING + ", seg #" + CamService.SEGMENT_COUNT + ")")
            : "Idle";
        String capStr = cap > 0 ? (cap + " MB") : "Unlimited";

        String[] missing = getMissingPermissions();
        String permLine;
        if (missing.length == 0){
            permLine = "Perms: All granted";
            permBtn.setText("Open App Settings (Battery / Perms)");
        } else {
            StringBuilder sb = new StringBuilder();
            for (int idx = 0; idx < missing.length; idx++){
                if (idx > 0) sb.append(", ");
                String shortName = missing[idx].substring(missing[idx].lastIndexOf('.') + 1);
                sb.append(shortName);
            }
            permLine = "Missing Perms: " + sb.toString();
            permBtn.setText("Grant Missing Permissions (" + missing.length + ")");
        }

        String dirPath = CamService.resolveBaseDir(this).getAbsolutePath();
        String lastLine = (CamService.LAST_MSG != null && CamService.LAST_MSG.length() > 0)
            ? ("\nLast: " + CamService.LAST_MSG) : "";

        statusView.setText("State: " + state
            + "\n" + permLine
            + "\nUsed: " + usedMb + " MB / " + capStr + " (" + count + " clips)"
            + "\nSegment: " + seg + "s | Disk Free: " + freeMb + " MB"
            + "\nDir: " + dirPath
            + lastLine + "\n");
    }

    void saveSettings(SharedPreferences sp, boolean showToast){
        int maxMb = CamService.DEFAULT_MAX_MB;
        int segSec = CamService.DEFAULT_SEGMENT_SEC;
        try { maxMb = Integer.parseInt(maxMbInput.getText().toString().trim()); } catch (Exception ignore){}
        try { segSec = Integer.parseInt(segSecInput.getText().toString().trim()); } catch (Exception ignore){}
        maxMb = CamService.clampMaxMb(maxMb);
        segSec = CamService.clampSegmentSec(segSec);
        boolean keep = keepAliveBox.isChecked();

        maxMbInput.setText(String.valueOf(maxMb));
        segSecInput.setText(String.valueOf(segSec));

        sp.edit()
            .putInt(CamService.KEY_MAX_MB, maxMb)
            .putInt(CamService.KEY_SEGMENT_SEC, segSec)
            .putBoolean(CamService.KEY_KEEP_ALIVE, keep)
            .commit();

        if (CamService.RECORDING){
            sendSvcAction("update_config", null);
        }
        if (showToast){
            Toast.makeText(this, "Saved: " + (maxMb > 0 ? maxMb + "MB" : "Unlimited") + " / " + segSec + "s", Toast.LENGTH_SHORT).show();
        }
    }

    void sendSvcAction(String action, String facing){
        Intent i = new Intent(MainActivity.this, CamService.class);
        i.putExtra("action", action);
        if (facing != null) i.putExtra("facing", facing);
        if ("video".equals(action) || "photo".equals(action)){
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        } else {
            startService(i);
        }
    }

    Button mk(String label, final String action, final String facing, final SharedPreferences sp){
        Button btn = new Button(this);
        btn.setText(label);
        btn.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                if (!hasCameraPerm()){
                    Toast.makeText(MainActivity.this, "Please grant CAMERA permission first", Toast.LENGTH_SHORT).show();
                    String[] missing = getMissingPermissions();
                    if (missing.length > 0){
                        requestPermissions(missing, REQ_PERMS);
                    } else {
                        openAppSettings();
                    }
                    return;
                }
                saveSettings(sp, false);
                sp.edit().putString(CamService.KEY_FACING, facing).commit();
                Intent i = new Intent(MainActivity.this, CamService.class);
                i.putExtra("action", action);
                i.putExtra("facing", facing);
                i.putExtra("seconds", 0);
                if ("photo".equals(action) && !CamService.RECORDING){
                    Toast.makeText(MainActivity.this, "Capturing " + facing + " photo...", Toast.LENGTH_SHORT).show();
                }
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                else startService(i);
                statusView.postDelayed(new Runnable(){ public void run(){ refreshStatus(); } }, 600L);
            }
        });
        return btn;
    }
}
