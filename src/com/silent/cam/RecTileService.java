package com.silent.cam;

import android.service.quicksettings.TileService;
import android.service.quicksettings.Tile;
import android.content.Intent;
import android.os.Build;

public class RecTileService extends TileService {
    @Override public void onClick(){
        boolean rec = CamService.RECORDING;
        Intent i = new Intent(this, CamService.class);
        if (rec){
            // 正在录：再点一下 = 明确停止并关闭自动续录标记
            i.putExtra("action", "stop");
        } else {
            i.putExtra("action", "video");
            String facing = "front";
            try { facing = getSharedPreferences(CamService.PREFS, MODE_PRIVATE).getString(CamService.KEY_FACING, "front"); } catch (Exception e){}
            i.putExtra("facing", facing);
            i.putExtra("seconds", 0);
        }
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        Tile t = getQsTile();
        if (t != null){
            t.setState(rec ? Tile.STATE_INACTIVE : Tile.STATE_ACTIVE);
            t.updateTile();
        }
    }
    @Override public void onStartListening(){
        Tile t = getQsTile();
        if (t != null){
            t.setState(CamService.RECORDING ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            t.updateTile();
        }
    }
}
