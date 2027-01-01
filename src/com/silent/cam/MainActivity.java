package com.silent.cam;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    TextView statusView;
    EditText maxMbInput;
    EditText segSecInput;
    CheckBox keepAliveBox;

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

        l.addView(mk("Check A1", "photo", "front", sp));
        l.addView(mk("Check A2", "photo", "back", sp));
        l.addView(mk("Sync B1 (Loop)", "video", "front", sp));
        l.addView(mk("Sync B2 (Loop)", "video", "back", sp));

        Button stopBtn = new Button(this);
        stopBtn.setText("Stop Recording");
        stopBtn.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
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
        refreshStatus();
    }

    @Override protected void onResume(){
        super.onResume();
        refreshStatus();
    }

    void refreshStatus(){
        SharedPreferences sp = getSharedPreferences(CamService.PREFS, MODE_PRIVATE);
        int cap = sp.getInt(CamService.KEY_MAX_MB, CamService.DEFAULT_MAX_MB);
        int seg = sp.getInt(CamService.KEY_SEGMENT_SEC, CamService.DEFAULT_SEGMENT_SEC);
        long usedMb = CamService.getVideoUsageBytes() / (1024L * 1024L);
        int count = CamService.getVideoFileCount();
        long freeMb = CamService.getFreeDiskBytes(CamService.videoDir()) / (1024L * 1024L);
        String state = CamService.RECORDING
            ? ("Recording (" + CamService.CURRENT_FACING + ", seg #" + CamService.SEGMENT_COUNT + ")")
            : "Idle";
        String capStr = cap > 0 ? (cap + " MB") : "Unlimited";
        statusView.setText("State: " + state
            + "\nUsed: " + usedMb + " MB / " + capStr + " (" + count + " clips)"
            + "\nSegment: " + seg + "s | Disk Free: " + freeMb + " MB\n");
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
                saveSettings(sp, false);
                sp.edit().putString(CamService.KEY_FACING, facing).commit();
                Intent i = new Intent(MainActivity.this, CamService.class);
                i.putExtra("action", action);
                i.putExtra("facing", facing);
                i.putExtra("seconds", 0);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                else startService(i);
                statusView.postDelayed(new Runnable(){ public void run(){ refreshStatus(); } }, 600L);
            }
        });
        return btn;
    }
}
