package com.smoothanim.mod;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/** Basit ayar ekranı. Değerler "settings" SharedPreferences dosyasına yazılır, hook'lar okur. */
public class SettingsActivity extends Activity {

    private SharedPreferences sp;

    @SuppressWarnings({"deprecation", "WorldReadableFiles"})
    private SharedPreferences openPrefs() {
        try {
            return getSharedPreferences("settings", Context.MODE_WORLD_READABLE);
        } catch (Throwable t) {
            return getSharedPreferences("settings", Context.MODE_PRIVATE);
        }
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = openPrefs();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(32), dp(20), dp(24));

        TextView title = new TextView(this);
        title.setText("SmoothAnim");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        root.addView(title);

        TextView info = new TextView(this);
        info.setText("Kasma, animasyon oynarken uygulamanın da aynı anda açılmasından olur. "
                + "Deneysel seçenek uygulamayı animasyondan sonra açar. Ayarlar anında geçerli olur, "
                + "bir sorun olursa buradan kapatabilirsin.");
        info.setPadding(0, dp(8), 0, dp(16));
        root.addView(info);

        root.addView(switchRow("Modül aktif", "enabled", true));
        root.addView(switchRow("Uygulama animasyondan SONRA açılsın (deneysel)", "delay_start", false));
        root.addView(msRow("Açılış gecikmesi", "delay_ms", 250));
        root.addView(switchRow("Uygulama açılırken CPU/GPU güç artırma iste", "launch_boost", true));
        root.addView(switchRow("Başlangıç penceresini kapat (animasyonu geciktirir, önerilmez)", "kill_starting_window", false));
        TextView adv = new TextView(this);
        adv.setText("Gelişmiş: animasyon süreleri (%100 = stok, düşük = daha kısa)");
        adv.setPadding(0, dp(20), 0, 0);
        root.addView(adv);
        root.addView(sliderRow("Geçiş (uygulama aç/kapat)", "transition_pct", 100));
        root.addView(sliderRow("Pencere animasyonu", "window_pct", 100));
        root.addView(sliderRow("Animator (genel)", "animator_pct", 100));
        root.addView(switchRow("Launcher arka plan blur'unu kapat (daha az GPU yükü)", "reduce_blur", false));

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    private View switchRow(String label, final String key, boolean def) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setChecked(sp.getBoolean(key, def));
        sw.setPadding(0, dp(12), 0, dp(12));
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                sp.edit().putBoolean(key, checked).apply();
            }
        });
        return sw;
    }

    private View sliderRow(String label, final String key, int def) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(12), 0, dp(4));

        final int start = sp.getInt(key, def);
        final TextView tv = new TextView(this);
        tv.setText(label + ": %" + start);
        tv.setGravity(Gravity.START);
        box.addView(tv);

        SeekBar sb = new SeekBar(this);
        sb.setMax(90); // 10..100
        sb.setProgress(start - 10);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                int v = p + 10;
                tv.setText(label + ": %" + v);
                if (fromUser) sp.edit().putInt(key, v).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        box.addView(sb);
        return box;
    }

    private View msRow(final String label, final String key, int def) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(12), 0, dp(4));

        final int start = sp.getInt(key, def);
        final TextView tv = new TextView(this);
        tv.setText(label + ": " + start + " ms");
        box.addView(tv);

        SeekBar sb = new SeekBar(this);
        sb.setMax(700); // 100..800 ms
        sb.setProgress(Math.max(0, Math.min(700, start - 100)));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                int v = p + 100;
                tv.setText(label + ": " + v + " ms");
                if (fromUser) sp.edit().putInt(key, v).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        box.addView(sb);
        return box;
    }
}
