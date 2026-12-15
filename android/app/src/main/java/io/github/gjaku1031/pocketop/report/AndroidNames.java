package io.github.gjaku1031.pocketop.report;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.display.DeviceProductInfo;
import android.hardware.display.DisplayManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.provider.Settings;
import android.view.Display;
import android.view.InputDevice;

import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.gui.AudioOut;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.moonlight.StreamPc;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 이 폰에서 기기와 머신의 이름이 나오는 자리들 ({@link KnownNames}). 새 종류의 기기를 다루면 여기에 더한다 */
final class AndroidNames {
    private static final Pattern SSH_VALUE = Pattern.compile("(?i)^\\s*(?:host|hostname|user|proxyjump)\\s*[= ]\\s*(.+)$");
    /** 문라이트가 모니터마다 간직한 주사율의 열쇠 ("DEL-61815-이름 2560x1440@120", MoonlightStream.monitorWho): 전에 쓴 모니터의 이름이 남아 있다 */
    private static final Pattern MONITOR_KEY = Pattern.compile("set\\.monitor-fps:(?:[A-Z]{3}-\\d+-?)?(.*?)(?: \\d+x\\d+)?@\\d+");
    private static final int MOST_BYTES = 1 << 20;

    private AndroidNames() { }

    static Map<String, KnownNames.Source> sources(Context app) {
        Map<String, KnownNames.Source> s = new LinkedHashMap<>();
        s.put("phone", to -> phone(app, to));
        s.put("display", to -> displays(app, to));
        s.put("audio", to -> sounds(app, to));
        s.put("input", AndroidNames::inputs);
        s.put("bluetooth", to -> bonded(app, to));
        s.put("pc", to -> pcs(app, to));
        s.put("ssh", AndroidNames::machines);
        return s;
    }

    private static void phone(Context app, Collection<String> to) {
        ContentResolver cr = app.getContentResolver();
        addNotModel(to, Settings.Global.getString(cr, Settings.Global.DEVICE_NAME));
        try {
            addNotModel(to, Settings.Secure.getString(cr, "bluetooth_name"));
        } catch (SecurityException e) {
            // 안드로이드 12 부터 막힌 판이 있다: 앱이 모르는 값이라 로그에도 없다
        }
    }

    /** 사람이 이름을 바꾸지 않은 폰과 폰에 든 스피커·마이크는 이름이 모델 번호다: 보고에는 모델이 있어야 한다 */
    private static void addNotModel(Collection<String> to, CharSequence name) {
        if (name != null && !Build.MODEL.contentEquals(name)) to.add(name.toString());
    }

    private static void displays(Context app, Collection<String> to) {
        for (Display d : app.getSystemService(DisplayManager.class).getDisplays()) {
            if (d.getDisplayId() == Display.DEFAULT_DISPLAY) continue;
            to.add(d.getName());
            if (Api.android12()) {
                // SurfaceFlinger 의 덤프가 적는 이름은 이쪽이다
                DeviceProductInfo info = d.getDeviceProductInfo();
                if (info != null) to.add(info.getName());
            }
        }
    }

    private static void sounds(Context app, Collection<String> to) {
        for (AudioDeviceInfo d : app.getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_INPUTS | AudioManager.GET_DEVICES_OUTPUTS)) addNotModel(to, d.getProductName());
        SharedPreferences p = app.getSharedPreferences(AudioOut.PREFS, Context.MODE_PRIVATE);
        // 고른 장치의 열쇠 "종류:이름". 지금 붙어 있지 않아도 로그에 적힌다
        for (String key : new String[]{AudioOut.PREF_TARGET, PocketopSettings.MIC_DEVICE}) {
            String v = p.getString(key, "");
            if (v.matches("\\d+:(?s:.+)")) addNotModel(to, v.substring(v.indexOf(':') + 1));
        }
    }

    /** 폰에 든 것(터치, 버튼)의 이름은 누구의 것도 아니라 둔다 */
    private static void inputs(Collection<String> to) {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && d.isExternal()) to.add(d.getName());
        }
    }

    /** 짝지은 기기. 권한이 없는 폰에서는 앱도 이 이름을 모른다: 실패가 아니다. 붙어 있는 것은 소리와 입력 장치에 이미 있다 */
    @SuppressLint("MissingPermission")   // 바로 아래에서 잡는다
    private static void bonded(Context app, Collection<String> to) {
        BluetoothManager m = app.getSystemService(BluetoothManager.class);
        BluetoothAdapter a = m == null ? null : m.getAdapter();
        if (a == null) return;
        try {
            for (BluetoothDevice d : a.getBondedDevices()) {
                to.add(d.getName());
                to.add(d.getAlias());
            }
        } catch (SecurityException e) {
            // 위의 말대로
        }
    }

    private static void pcs(Context app, Collection<String> to) {
        SharedPreferences moon = app.getSharedPreferences("moonlight", Context.MODE_PRIVATE);
        List<StreamPc> pcs = StreamPc.decodeList(moon.getString("pcs", "[]"));
        StreamPc one = StreamPc.fromJson(moon.getString("pc", "{}"));
        if (one != null) pcs.add(one);
        for (StreamPc pc : pcs) {
            to.add(pc.name);
            for (StreamPc.Endpoint e : pc.routes()) to.add(e.address);
        }
        for (String key : moon.getAll().keySet()) {
            Matcher k = MONITOR_KEY.matcher(key);
            if (k.matches()) to.add(k.group(1));
        }
    }

    private static void machines(Collection<String> to) throws IOException {
        File root = LinuxRuntime.root();
        for (String l : lines(root, new File(LinuxRuntime.hostHome(), ".ssh/config"))) {
            Matcher m = SSH_VALUE.matcher(l);
            if (m.matches()) for (String w : m.group(1).split("[\\s,\"]+")) if (!w.matches(".*[*?!].*")) to.add(w);
        }
        to.addAll(lines(root, new File(root, "etc/hostname")));
    }

    /**
     * 우분투의 파일. 없으면 빈 목록, 있는데 읽지 못하면 던진다. 링크는 우분투의 뿌리에서 따라간다(설정을 다른 폴더에 두고 잇는 사람이 많다):
     * 여기서 읽은 글은 보고에 실리지 않고 지울 이름으로만 쓴다
     */
    static List<String> lines(File root, File f) throws IOException {
        Path at = guest(root, guest(root, f.getParentFile().toPath()).resolve(f.getName()));
        if (!Files.isRegularFile(at)) return List.of();
        if (Files.size(at) > MOST_BYTES) throw new IOException("너무 큼");
        return List.of(new String(Files.readAllBytes(at), StandardCharsets.UTF_8).split("[\r\n]+"));
    }

    private static Path guest(File root, Path p) throws IOException {
        for (int n = 0; n < 8 && Files.isSymbolicLink(p); n++) {
            Path to = Files.readSymbolicLink(p);
            p = to.isAbsolute() ? new File(root, to.toString()).toPath() : p.resolveSibling(to);
        }
        return p;
    }
}
