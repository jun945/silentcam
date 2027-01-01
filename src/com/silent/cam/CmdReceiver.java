package com.silent.cam;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

public class CmdReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i){
        String action = i.getStringExtra("action");
        if (action == null && CamService.ACTION_RESTART.equals(i.getAction())){
            action = "resume";
        }
        if (action == null) return;

        Intent s = new Intent(c, CamService.class);
        s.putExtra("action", action);
        if (i.hasExtra("facing")) s.putExtra("facing", i.getStringExtra("facing"));
        if (i.hasExtra("seconds")) s.putExtra("seconds", i.getIntExtra("seconds", 0));
        if (i.hasExtra("max_mb")) s.putExtra("max_mb", i.getIntExtra("max_mb", CamService.DEFAULT_MAX_MB));
        if (i.hasExtra("segment")) s.putExtra("segment", i.getIntExtra("segment", CamService.DEFAULT_SEGMENT_SEC));
        if (i.hasExtra("keep_alive")) s.putExtra("keep_alive", i.getBooleanExtra("keep_alive", true));

        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s);
            else c.startService(s);
        } catch (Exception e){
            Log.w(CamService.TAG, "CmdReceiver start service failed: " + e);
        }
    }
}
