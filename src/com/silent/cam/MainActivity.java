package com.silent.cam;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;

public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        SharedPreferences sp = getSharedPreferences("sc", MODE_PRIVATE);

        Button photoF = mk("Check A1", "photo", "front", sp);
        Button photoB = mk("Check A2", "photo", "back", sp);
        Button recF   = mk("Sync B1", "video", "front", sp);
        Button recB   = mk("Sync B2", "video", "back", sp);
        l.addView(photoF); l.addView(photoB); l.addView(recF); l.addView(recB);
        setContentView(l);
    }
    Button mk(String label, final String action, final String facing, final SharedPreferences sp){
        Button btn = new Button(this);
        btn.setText(label);
        btn.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                sp.edit().putString("facing", facing).commit();
                Intent i = new Intent(MainActivity.this, CamService.class);
                i.putExtra("action", action);
                i.putExtra("facing", facing);
                if (CamService.RECORDING) i.putExtra("seconds", 0);   // 停止
                if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                else startService(i);
            }
        });
        return btn;
    }
}
