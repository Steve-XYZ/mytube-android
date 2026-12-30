package com.mytube.android.ui.browser;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Button;

/** Standalone test APK process. No network, WebView, credentials or identity provider. */
public final class OfflineBrowser extends Activity {
    @Override
    @SuppressWarnings("deprecation")
    public void onCreate(Bundle state) {
        super.onCreate(state);
        Intent incoming = getIntent();
        Intent page = Intent.ACTION_CHOOSER.equals(incoming.getAction())
                ? incoming.getParcelableExtra(Intent.EXTRA_INTENT) : incoming;
        if (page == null || !Intent.ACTION_VIEW.equals(page.getAction())
                || !page.hasCategory(Intent.CATEGORY_BROWSABLE)
                || !"https://accounts.google.com/".equals(page.getDataString())
                || page.getClipData() != null) {
            finish();
            return;
        }
        SharedPreferences session = getSharedPreferences("fixture", MODE_PRIVATE);
        Button toggle = new Button(this);
        toggle.setAllCaps(false);
        toggle.setText(session.getBoolean("active", false) ? "Mock sign out" : "Mock sign in");
        toggle.setOnClickListener(view -> {
            boolean active = !session.getBoolean("active", false);
            session.edit().putBoolean("active", active).apply();
            toggle.setText(active ? "Mock sign out" : "Mock sign in");
        });
        setContentView(toggle);
    }
}
