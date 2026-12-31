package app.lop.pikpakbridge.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import app.lop.pikpakbridge.core.Launchers;

public class TrampolineActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            String mode = getIntent().getStringExtra("mode");
            if ("launch_magnet".equals(mode)) {
                Launchers.launchMagnetForeground(this, getIntent().getStringExtra("magnet"), getIntent().getStringExtra("pkg"));
            } else if ("copy".equals(mode)) {
                Launchers.copyText(this, getIntent().getStringExtra("text"));
            } else if ("cat_search".equals(mode)) {
                Launchers.openCatWithKeyword(this, getIntent().getStringExtra("keyword"));
            } else {
                Intent it = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it);
            }
        } catch (Throwable ignored) {
        } finally {
            finish();
            overridePendingTransition(0, 0);
        }
    }
}
