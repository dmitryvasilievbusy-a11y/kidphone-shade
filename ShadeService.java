package com.example.shade;

import android.accessibilityservice.AccessibilityService;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Шторка в стиле Material (Android 7).
 * Уведомления читаются через службу специальных возможностей, окна рисуются
 * как TYPE_ACCESSIBILITY_OVERLAY — отдельные разрешения на это не нужны.
 */
public class ShadeService extends AccessibilityService {

    private static final int MAX_ITEMS = 50;
    private static final int PANEL = 0xFF263238;
    private static final int ON = 0xFFFFFFFF;
    private static final int OFF = 0xFF78909C;
    private static final int ACCENT = 0xFF00BCD4;

    private static class Item {
        String pkg, app, title, text;
        long time;
    }

    private static class Tile {
        LinearLayout view;
        ImageView icon;
        TextView label;

        void set(boolean on, String text) {
            icon.setColorFilter(on ? ON : OFF);
            label.setTextColor(on ? ON : OFF);
            if (text != null) label.setText(text);
        }
    }

    private final List<Item> items = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private View edgeView;
    private LinearLayout shadeRoot, list;
    private TextView clock, date, alarmText, status, batteryText;
    private SeekBar brightness;
    private Tile tWifi, tBt, tDnd, tSim, tAir, tRot, tTorch, tLoc;
    private View alarmRow;
    private boolean shown = false;
    private boolean torchOn = false;
    private int batteryPct = -1;
    private float density;

    private final BroadcastReceiver batteryRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            batteryPct = level * 100 / scale;
            if (batteryText != null) batteryText.setText(batteryPct + " %");
        }
    };

    private int dp(float v) { return (int) (v * density + 0.5f); }

    @Override
    protected void onServiceConnected() {
        density = getResources().getDisplayMetrics().density;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        registerReceiver(batteryRx, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        buildShade();
        addEdgeTrigger();
    }

    @Override
    public void onDestroy() {
        try { unregisterReceiver(batteryRx); } catch (Exception ignored) { }
        try { if (edgeView != null) wm.removeView(edgeView); } catch (Exception ignored) { }
        try { if (shown) wm.removeView(shadeRoot); } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override public void onInterrupt() { }

    // ---------- чтение уведомлений ----------

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return;

        Item it = new Item();
        it.pkg = e.getPackageName() == null ? "" : e.getPackageName().toString();
        it.time = System.currentTimeMillis();
        it.app = appLabel(it.pkg);

        Object data = e.getParcelableData();
        if (data instanceof Notification) {
            Bundle x = ((Notification) data).extras;
            if (x != null) {
                CharSequence t = x.getCharSequence(Notification.EXTRA_TITLE);
                CharSequence b = x.getCharSequence(Notification.EXTRA_BIG_TEXT);
                if (b == null) b = x.getCharSequence(Notification.EXTRA_TEXT);
                it.title = t == null ? null : t.toString();
                it.text = b == null ? null : b.toString();
            }
        }
        if (it.title == null && it.text == null) {
            StringBuilder sb = new StringBuilder();
            for (CharSequence cs : e.getText()) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(cs);
            }
            it.text = sb.toString();
        }
        if ((it.title == null || it.title.isEmpty()) && (it.text == null || it.text.isEmpty())) return;

        for (int i = items.size() - 1; i >= 0; i--) {
            Item o = items.get(i);
            if (o.pkg.equals(it.pkg) && eq(o.title, it.title) && eq(o.text, it.text)) items.remove(i);
        }
        items.add(0, it);
        while (items.size() > MAX_ITEMS) items.remove(items.size() - 1);
        if (shown) refreshList();
    }

    private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception ex) {
            return pkg;
        }
    }

    // ---------- жест открытия ----------

    private void addEdgeTrigger() {
        edgeView = new View(this);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(14),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP;
        final float[] startY = {0};
        edgeView.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startY[0] = ev.getRawY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!shown && ev.getRawY() - startY[0] > dp(30)) showShade();
                    return true;
                default:
                    return true;
            }
        });
        wm.addView(edgeView, lp);
    }

    // ---------- построение шторки ----------

    private void buildShade() {
        shadeRoot = new LinearLayout(this);
        shadeRoot.setOrientation(LinearLayout.VERTICAL);
        shadeRoot.setBackgroundColor(0xCC000000);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        // --- тёмная панель ---
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(PANEL);
        panel.setPadding(dp(10), dp(6), dp(10), dp(6));

        // строка статуса: оператор | заряд | шестерёнка | аккаунт
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        status = text("", 10, OFF);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        top.addView(icon(R.drawable.ic_battery, 14, ON));
        batteryText = text(batteryPct < 0 ? "" : batteryPct + " %", 10, ON);
        top.addView(batteryText);
        ImageView gear = icon(R.drawable.ic_settings, 18, ON);
        gear.setPadding(dp(6), 0, dp(6), 0);
        gear.setOnClickListener(v -> openSettings(Settings.ACTION_SETTINGS));
        top.addView(gear);
        ImageView acc = icon(R.drawable.ic_account, 18, ACCENT);
        top.addView(acc);
        panel.addView(top);

        // время + дата + будильник
        clock = text("--:--", 26, ON);
        panel.addView(clock);
        LinearLayout dateRow = new LinearLayout(this);
        dateRow.setOrientation(LinearLayout.HORIZONTAL);
        dateRow.setGravity(Gravity.CENTER_VERTICAL);
        date = text("", 11, 0xFFB0BEC5);
        dateRow.addView(date);
        alarmRow = icon(R.drawable.ic_alarm, 13, 0xFFB0BEC5);
        ((LinearLayout.LayoutParams) alarmRow.getLayoutParams()).leftMargin = dp(8);
        dateRow.addView(alarmRow);
        alarmText = text("", 11, 0xFFB0BEC5);
        alarmText.setPadding(dp(2), 0, 0, 0);
        dateRow.addView(alarmText);
        panel.addView(dateRow);

        // яркость
        LinearLayout br = new LinearLayout(this);
        br.setOrientation(LinearLayout.HORIZONTAL);
        br.setGravity(Gravity.CENTER_VERTICAL);
        br.setPadding(0, dp(8), 0, dp(4));
        brightness = new SeekBar(this);
        brightness.setMax(255);
        brightness.setProgressTintList(ColorStateList.valueOf(ACCENT));
        brightness.setThumbTintList(ColorStateList.valueOf(ON));
        brightness.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                if (Settings.System.canWrite(ShadeService.this)) {
                    Settings.System.putInt(getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS_MODE,
                            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                    Settings.System.putInt(getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS, Math.max(1, p));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {
                if (!Settings.System.canWrite(ShadeService.this)) requestWrite();
            }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        br.addView(icon(R.drawable.ic_brightness, 18, ON));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        sp.leftMargin = dp(6);
        br.addView(brightness, sp);
        panel.addView(br);

        // плитки: 2 крупные + 2 ряда по 3
        LinearLayout row1 = tileRow();
        tWifi = tile(R.drawable.ic_wifi, "Wi-Fi", true, v -> { toggleWifi(); later(); });
        tBt = tile(R.drawable.ic_bluetooth, "Bluetooth", true, v -> { toggleBt(); later(); });
        row1.addView(tWifi.view);
        row1.addView(tBt.view);
        panel.addView(row1);

        LinearLayout row2 = tileRow();
        tDnd = tile(R.drawable.ic_dnd, "Не беспокоить", false, v -> { toggleDnd(); later(); });
        tSim = tile(R.drawable.ic_sim, "Нет SIM-карты", false, v -> openSettings(Settings.ACTION_WIRELESS_SETTINGS));
        tAir = tile(R.drawable.ic_airplane, "Режим полёта", false, v -> openSettings(Settings.ACTION_AIRPLANE_MODE_SETTINGS));
        row2.addView(tDnd.view);
        row2.addView(tSim.view);
        row2.addView(tAir.view);
        panel.addView(row2);

        LinearLayout row3 = tileRow();
        tRot = tile(R.drawable.ic_rotation, "Вертикальная ориентация", false, v -> { toggleRotation(); later(); });
        tTorch = tile(R.drawable.ic_torch, "Фонарик", false, v -> { toggleTorch(); later(); });
        tLoc = tile(R.drawable.ic_location, "Передача геоданных", false, v -> openSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
        row3.addView(tRot.view);
        row3.addView(tTorch.view);
        row3.addView(tLoc.view);
        panel.addView(row3);

        content.addView(panel);

        // --- карточки уведомлений ---
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(6), dp(8), dp(6), dp(8));
        content.addView(list);

        ScrollView sv = new ScrollView(this);
        sv.addView(content);
        shadeRoot.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // --- нижняя полоса ---
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(PANEL);
        TextView clear = barButton("ОЧИСТИТЬ", v -> { items.clear(); refreshList(); });
        TextView close = barButton("ЗАКРЫТЬ", v -> hideShade());
        bar.addView(clear, new LinearLayout.LayoutParams(0, dp(40), 1));
        bar.addView(close, new LinearLayout.LayoutParams(0, dp(40), 1));
        shadeRoot.addView(bar);
    }

    private void showShade() {
        if (shown) return;
        shown = true;
        refreshAll();
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        wm.addView(shadeRoot, lp);
        shadeRoot.setTranslationY(-dp(300));
        shadeRoot.animate().translationY(0).setDuration(180).start();
    }

    private void hideShade() {
        if (!shown) return;
        shown = false;
        shadeRoot.animate().translationY(-dp(300)).setDuration(150).withEndAction(() -> {
            try { wm.removeView(shadeRoot); } catch (Exception ignored) { }
        }).start();
    }

    // ---------- обновление данных ----------

    private void later() { handler.postDelayed(this::refreshTiles, 600); }

    private void refreshAll() {
        Date now = new Date();
        clock.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(now));
        date.setText(cap(new SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(now)));

        try {
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            AlarmManager.AlarmClockInfo ai = am.getNextAlarmClock();
            if (ai != null) {
                alarmRow.setVisibility(View.VISIBLE);
                alarmText.setVisibility(View.VISIBLE);
                alarmText.setText(new SimpleDateFormat("EEE HH:mm", Locale.getDefault())
                        .format(new Date(ai.getTriggerTime())));
            } else {
                alarmRow.setVisibility(View.GONE);
                alarmText.setVisibility(View.GONE);
            }
        } catch (Exception ignored) { }

        try {
            brightness.setProgress(Settings.System.getInt(getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS));
        } catch (Exception ignored) { }

        refreshTiles();
        refreshList();
    }

    private void refreshTiles() {
        // Wi-Fi
        try {
            WifiManager w = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            boolean on = w.isWifiEnabled();
            String name = "Wi-Fi";
            if (on && w.getConnectionInfo() != null) {
                String s = w.getConnectionInfo().getSSID();
                if (s != null && !s.contains("unknown ssid")) name = s.replace("\"", "");
            }
            tWifi.set(on, name);
        } catch (Exception e) { tWifi.set(false, "Wi-Fi"); }

        // Bluetooth
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            tBt.set(a != null && a.isEnabled(), "Bluetooth");
        } catch (Exception e) { tBt.set(false, "Bluetooth"); }

        // Не беспокоить
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            tDnd.set(nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL,
                    "Не беспокоить");
        } catch (Exception e) { tDnd.set(false, "Не беспокоить"); }

        // SIM и строка статуса
        try {
            TelephonyManager tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            boolean absent = tm.getSimState() == TelephonyManager.SIM_STATE_ABSENT;
            String op = tm.getNetworkOperatorName();
            boolean hasNet = op != null && !op.isEmpty();
            tSim.set(!absent, absent ? "Нет SIM-карты" : (hasNet ? op : "SIM-карта"));
            status.setText(hasNet ? op : "Только экстренные вызовы");
        } catch (Exception e) {
            tSim.set(false, "SIM-карта");
            status.setText("");
        }

        // Режим полёта
        try {
            tAir.set(Settings.Global.getInt(getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1,
                    "Режим полёта");
        } catch (Exception e) { tAir.set(false, "Режим полёта"); }

        // Ориентация
        try {
            boolean auto = Settings.System.getInt(getContentResolver(),
                    Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
            tRot.set(true, auto ? "Автоповорот" : "Вертикальная ориентация");
        } catch (Exception e) { tRot.set(true, "Вертикальная ориентация"); }

        // Фонарик
        tTorch.set(torchOn, "Фонарик");

        // Геоданные
        try {
            tLoc.set(Settings.Secure.getInt(getContentResolver(), Settings.Secure.LOCATION_MODE, 0) != 0,
                    "Передача геоданных");
        } catch (Exception e) { tLoc.set(false, "Передача геоданных"); }
    }

    private void refreshList() {
        list.removeAllViews();
        if (items.isEmpty()) {
            TextView empty = text("Нет уведомлений", 13, 0xFFB0BEC5);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(24), 0, dp(24));
            list.addView(empty);
            return;
        }
        SimpleDateFormat f = new SimpleDateFormat("HH:mm", Locale.getDefault());
        for (final Item it : items) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setPadding(dp(10), dp(8), dp(10), dp(8));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.WHITE);
            bg.setCornerRadius(dp(2));
            card.setBackground(bg);
            card.setElevation(dp(2));

            ImageView ic = new ImageView(this);
            try {
                Drawable d = getPackageManager().getApplicationIcon(it.pkg);
                ic.setImageDrawable(d);
            } catch (Exception e) {
                ic.setImageResource(R.drawable.ic_bell);
            }
            card.addView(ic, new LinearLayout.LayoutParams(dp(30), dp(30)));

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(10), 0, 0, 0);
            col.addView(text(it.app + " · " + f.format(new Date(it.time)), 10, ACCENT));
            if (it.title != null && !it.title.isEmpty()) col.addView(text(it.title, 13, 0xFF212121));
            if (it.text != null && !it.text.isEmpty()) col.addView(text(it.text, 11, 0xFF616161));
            card.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            card.setOnClickListener(v -> {
                hideShade();
                Intent li = getPackageManager().getLaunchIntentForPackage(it.pkg);
                if (li != null) {
                    li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(li);
                }
            });
            card.setOnLongClickListener(v -> { items.remove(it); refreshList(); return true; });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            list.addView(card, lp);
        }
    }

    // ---------- действия плиток ----------

    private void toggleWifi() {
        try {
            WifiManager w = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            w.setWifiEnabled(!w.isWifiEnabled());
        } catch (Exception ignored) { }
    }

    private void toggleBt() {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null) return;
            if (a.isEnabled()) a.disable(); else a.enable();
        } catch (Exception ignored) { }
    }

    private void toggleTorch() {
        try {
            CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
            String[] ids = cm.getCameraIdList();
            if (ids.length == 0) return;
            torchOn = !torchOn;
            cm.setTorchMode(ids[0], torchOn);
        } catch (Exception e) {
            torchOn = false;
            toast("Фонарик недоступен");
        }
    }

    private void toggleDnd() {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (!nm.isNotificationPolicyAccessGranted()) {
                openSettings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
                return;
            }
            boolean off = nm.getCurrentInterruptionFilter() == NotificationManager.INTERRUPTION_FILTER_ALL;
            nm.setInterruptionFilter(off ? NotificationManager.INTERRUPTION_FILTER_NONE
                    : NotificationManager.INTERRUPTION_FILTER_ALL);
        } catch (Exception e) { toast("Недоступно в этой прошивке"); }
    }

    private void toggleRotation() {
        if (!Settings.System.canWrite(this)) { requestWrite(); return; }
        try {
            int cur = Settings.System.getInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0);
            Settings.System.putInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, cur == 1 ? 0 : 1);
        } catch (Exception ignored) { }
    }

    private void requestWrite() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            hideShade();
            startActivity(i);
        } catch (Exception e) {
            toast("Нет разрешения на изменение настроек (нужен adb)");
        }
    }

    private void openSettings(String action) {
        try {
            Intent i = new Intent(action);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            hideShade();
            startActivity(i);
        } catch (Exception e) {
            toast("Этот экран недоступен в прошивке");
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---------- виджеты ----------

    private static String cap(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private ImageView icon(int res, int sizeDp, int color) {
        ImageView v = new ImageView(this);
        v.setImageResource(res);
        v.setColorFilter(color);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return v;
    }

    private LinearLayout tileRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(4), 0, dp(4));
        return r;
    }

    private Tile tile(int iconRes, String label, boolean arrow, View.OnClickListener l) {
        Tile t = new Tile();
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.setPadding(dp(2), dp(4), dp(2), dp(4));
        v.setOnClickListener(l);

        t.icon = new ImageView(this);
        t.icon.setImageResource(iconRes);
        v.addView(t.icon, new LinearLayout.LayoutParams(dp(24), dp(24)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        t.label = text(label, 10, OFF);
        t.label.setGravity(Gravity.CENTER);
        t.label.setMaxLines(2);
        t.label.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(t.label, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (arrow) row.addView(icon(R.drawable.ic_arrow, 14, OFF));
        v.addView(row);

        v.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        t.view = v;
        t.set(false, null);
        return t;
    }

    private TextView barButton(String label, View.OnClickListener l) {
        TextView t = text(label, 12, ACCENT);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(l);
        return t;
    }
}
