package com.silent.cam;

import android.service.quicksettings.TileService;
import android.service.quicksettings.Tile;
import android.content.Intent;
import android.os.Build;

public class RecTileService extends TileService {
    @Override public void onClick(){
        boolean rec = CamService.RECORDING;
        Intent i = new Intent(this, CamService.class);
        i.putExtra("action", "video");
        if (rec){
            // 正在录：再点一下 = 停止
            i.putExtra("seconds", 0);
        } else {
            String facing = "front";
            try { facing = getSharedPreferences("sc", MODE_PRIVATE).getString("facing", "front"); } catch (Exception e){}
            i.putExtra("facing", facing);
        }
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
    }
    @Override public void onStartListening(){
        Tile t = getQsTile();
        if (t != null){
            t.setState(CamService.RECORDING ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            t.updateTile();
        }
    }
}
