package cn.xiaojing.duo;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.ActivityManager;
import android.content.Intent;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Display;

public final class StartActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent stage = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if ("Retroid Pocket Duo".equals(Build.MODEL)) {
                Display screen = getSystemService(DisplayManager.class).getDisplay(2);
                Point size = new Point();
                if (screen != null && screen.getState() == Display.STATE_ON) {
                    screen.getRealSize(size);
                    if (Math.min(size.x,size.y)==960 && Math.max(size.x,size.y)==1280 &&
                        (Build.VERSION.SDK_INT < 29 || getSystemService(ActivityManager.class).isActivityStartAllowedOnDisplay(this,2,stage))) {
                        startActivity(stage, ActivityOptions.makeBasic().setLaunchDisplayId(2).toBundle());
                        return;
                    }
                }
            }
            startActivity(stage);
        } catch (SecurityException | IllegalArgumentException unavailable) {
            startActivity(stage);
        } finally {
            finish();
        }
    }
}
