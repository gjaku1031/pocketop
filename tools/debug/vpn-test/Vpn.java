package com.example.vpntest;

import android.content.Intent;
import android.net.DnsResolver;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * 198.51.100.0/24 만 맡는 VPN. 거기 오는 것에 {@link Packets} 이 이 자리에서 답한다. 다른 이름은 폰의 해석기에 물어 준다.
 * 인텐트의 값: {@code all}(모든 주소를 맡는다), {@code skip}(이 VPN 에서 뺄 앱).
 */
public final class Vpn extends VpnService {
    private static final String TAG = "VpnTest";
    private ParcelFileDescriptor tun;

    @Override public int onStartCommand(Intent i, int flags, int id) {
        close();
        if (i == null || !i.getBooleanExtra("on", true)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            Builder b = new Builder().setSession("VPN test").setMtu(1400).setBlocking(true)
                    .addAddress("198.51.100.1", 32).addDnsServer("198.51.100.53")
                    .addRoute(i.getBooleanExtra("all", false) ? "0.0.0.0" : "198.51.100.0", i.getBooleanExtra("all", false) ? 0 : 24)
                    .addDisallowedApplication(getPackageName());   // 다른 이름을 묻는 것은 이 VPN 밖으로
            if (i.getBooleanExtra("free6", false)) b.allowFamily(android.system.OsConstants.AF_INET6);
            if (i.getStringExtra("skip") != null) b.addDisallowedApplication(i.getStringExtra("skip"));
            tun = b.establish();
            if (tun == null) throw new IOException("not allowed");
            ParcelFileDescriptor mine = tun;
            new Thread(() -> serve(mine), "tun").start();
            Log.i(TAG, "on");
        } catch (Exception e) {
            Log.e(TAG, "cannot start", e);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void serve(ParcelFileDescriptor t) {
        FileOutputStream out = new FileOutputStream(t.getFileDescriptor());
        byte[] b = new byte[32767];
        try (FileInputStream in = new FileInputStream(t.getFileDescriptor())) {
            for (int n; (n = in.read(b)) > 0; ) {
                byte[] p = java.util.Arrays.copyOf(b, n);
                byte[] name = Packets.otherName(p);
                if (name != null) {
                    DnsResolver.getInstance().rawQuery(null, name, DnsResolver.FLAG_EMPTY, Runnable::run, null, new DnsResolver.Callback<byte[]>() {
                        @Override public void onAnswer(byte[] answer, int rcode) { send(out, Packets.udpAnswer(p, answer)); }

                        @Override public void onError(DnsResolver.DnsException e) { Log.i(TAG, "name: " + e); }
                    });
                } else {
                    byte[] a = Packets.answer(p);
                    Log.i(TAG, Packets.name(p) + (a == null ? " (no answer)" : ""));
                    if (a != null) send(out, a);
                }
            }
        } catch (IOException e) {
            Log.i(TAG, "off: " + e.getMessage());
        }
    }

    private static void send(FileOutputStream out, byte[] p) {
        try {
            synchronized (out) {
                out.write(p);
            }
        } catch (IOException e) {
            Log.i(TAG, "send: " + e.getMessage());
        }
    }

    private void close() {
        try {
            if (tun != null) tun.close();
        } catch (IOException e) {
            Log.i(TAG, "close: " + e.getMessage());
        }
        tun = null;
    }

    @Override public void onRevoke() {
        close();
        stopSelf();
    }

    @Override public void onDestroy() { close(); }
}
