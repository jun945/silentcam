package com.silent.cam;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

public class CmdReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i){
        Intent s = new Intent(c, CamService.class);
        s.putExtra("action", i.getStringExtra("action"));
        s.putExtra("facing", i.getStringExtra("facing"));
        s.putExtra("seconds", i.getIntExtra("seconds", 5));
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s);
        else c.startService(s);
    }
}
