package com.example.vpntest;

import android.app.Activity;
import android.content.Intent;
import android.net.VpnService;
import android.os.Bundle;
import android.widget.TextView;

/** 켜고 끄는 화면. 열면 켜고, {@code --ez on false} 로 열면 끈다. 나머지 값은 {@link Vpn} 에 그대로 넘긴다 */
public final class Main extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        go(getIntent());
    }

    @Override protected void onNewIntent(Intent i) { go(i); }

    private void go(Intent i) {
        setIntent(i);
        boolean on = i.getBooleanExtra("on", true);
        Intent ask = on ? VpnService.prepare(this) : null;
        if (ask != null) {
            show("Allow the VPN connection");
            startActivityForResult(ask, 1);
            return;
        }
        startService(new Intent(this, Vpn.class).putExtras(i).putExtra("on", on));
        show(on ? "Test VPN on: 198.51.100.0/24, vpn.example.com" : "Test VPN off");
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (result == RESULT_OK) go(getIntent());
        else show("Not allowed");
    }

    private void show(String s) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setPadding(48, 200, 48, 48);
        setContentView(v);
    }
}
