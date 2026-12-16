package com.kang.metronome;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends Activity {
    static final int BLUE = Color.rgb(30, 90, 160);
    static final int LIGHT = Color.rgb(220, 236, 250);
    static final int ORANGE = Color.rgb(240, 120, 60);
    static final int DARK = Color.rgb(25, 40, 60);

    int bpm = 90, beats = 4, subdiv = 1, rampMode = 0; // ramp: 0 off,1 every4bars+2,2 every8bars+2
    boolean playing = false;
    volatile int accentMask = 1; // bit i = 第 i+1 拍重音，可複選
    volatile int currentBeat = -1;
    int rampTarget = 0, barCount = 0;
    long startNano = 0, playStartMs = 0;
    volatile boolean threadRun = false;
    Thread thread;
    SoundPool pool; int sndAccent, sndNormal, sndSub;
    Handler handler = new Handler(Looper.getMainLooper());
    SharedPreferences prefs;

    TextView bpmText, tempoText, timerText, rampText;
    SeekBar bpmBar;
    Button playBtn;
    PendulumView pendulum;
    LinearLayout dotsRow;
    final ArrayList<Button> beatBtns = new ArrayList<Button>();
    final ArrayList<Button> subBtns = new ArrayList<Button>();
    final ArrayList<Button> presetBtns = new ArrayList<Button>();
    // 常用預設預設值：名稱、BPM、拍號、細分拍；長按可存目前設定覆蓋
    static final String[] PRESET_NAMES = {"慢練", "基礎", "中速", "快板", "三拍", "六拍"};
    static final int[] PRESET_BPM = {60, 80, 100, 120, 90, 72};
    static final int[] PRESET_BEATS = {4, 4, 4, 4, 3, 6};
    Button accentBtn, rampBtn;
    final ArrayList<Long> taps = new ArrayList<Long>();

    int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        // 使用時螢幕不熄滅（練樂器不用一直碰螢幕）
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("metronome", MODE_PRIVATE);
        bpm = prefs.getInt("bpm", 90); beats = prefs.getInt("beats", 4);
        subdiv = prefs.getInt("subdiv", 1);
        accentMask = prefs.contains("accentMask")
            ? AccentMask.sanitize(prefs.getInt("accentMask", 1))
            : AccentMask.defaultMask(prefs.getBoolean("accent", true));
        initSound();
        buildUi();
        refreshAll();
    }

    void save() {
        prefs.edit().putInt("bpm", bpm).putInt("beats", beats)
            .putInt("subdiv", subdiv).putInt("accentMask", accentMask)
            .putBoolean("accent", accentMask != 0).apply(); // accent 保留舊版相容
    }

    // ---------- sound: synthesized clicks ----------
    void initSound() {
        try {
            AudioAttributes aa = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
            pool = new SoundPool.Builder().setMaxStreams(4).setAudioAttributes(aa).build();
            sndAccent = pool.load(writeClick("accent.wav", 2000, 0.9), 1);
            sndNormal = pool.load(writeClick("normal.wav", 1250, 0.7), 1);
            sndSub = pool.load(writeClick("sub.wav", 850, 0.35), 1);
        } catch (Exception e) { pool = null; }
    }

    String writeClick(String name, double freq, double vol) throws Exception {
        int rate = 44100, n = rate * 60 / 1000;
        File f = new File(getCacheDir(), name);
        FileOutputStream out = new FileOutputStream(f);
        byte[] hdr = new byte[44];
        int dataLen = n * 2;
        System.arraycopy("RIFF".getBytes("ASCII"), 0, hdr, 0, 4);
        put32(hdr, 4, 36 + dataLen); System.arraycopy("WAVEfmt ".getBytes("ASCII"), 0, hdr, 8, 8);
        put32(hdr, 16, 16); put16(hdr, 20, 1); put16(hdr, 22, 1);
        put32(hdr, 24, rate); put32(hdr, 28, rate * 2); put16(hdr, 32, 2); put16(hdr, 34, 16);
        System.arraycopy("data".getBytes("ASCII"), 0, hdr, 36, 4); put32(hdr, 40, dataLen);
        out.write(hdr);
        byte[] data = new byte[dataLen];
        for (int i = 0; i < n; i++) {
            double t = (double) i / rate;
            double env = Math.exp(-t * 90);
            short v = (short) (Math.sin(2 * Math.PI * freq * t) * env * vol * 32767);
            data[i * 2] = (byte) (v & 0xff); data[i * 2 + 1] = (byte) ((v >> 8) & 0xff);
        }
        out.write(data); out.close();
        return f.getAbsolutePath();
    }
    void put32(byte[] a, int o, int v) { for (int i = 0; i < 4; i++) a[o + i] = (byte) ((v >> (8 * i)) & 0xff); }
    void put16(byte[] a, int o, int v) { a[o] = (byte) (v & 0xff); a[o + 1] = (byte) ((v >> 8) & 0xff); }

    void click(int id) { if (pool != null && id != 0) pool.play(id, 1f, 1f, 1, 0, 1f); }

    // ---------- UI ----------
    TextView label(String s, float sp, boolean bold) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(sp);
        t.setTextColor(DARK); t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }
    Button btn(String s) {
        Button b = new Button(this); b.setText(s); b.setTextSize(15);
        b.setAllCaps(false); b.setSingleLine(true);
        b.setMinimumHeight(0); b.setMinHeight(0);
        b.setPadding(dp(2), 0, dp(2), 0);
        return b;
    }
    LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL); r.setGravity(Gravity.CENTER);
        return r;
    }
    LinearLayout.LayoutParams weight() { return weightH(40); }
    LinearLayout.LayoutParams weightH(int hDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(hDp), 1);
        p.setMargins(dp(2), dp(2), dp(2), dp(2)); return p;
    }
    LinearLayout.LayoutParams fixedW(int wDp, int hDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(wDp), dp(hDp));
        p.setMargins(dp(2), dp(2), dp(2), dp(2)); return p;
    }

    void buildUi() {
        // 一頁看完所有功能，不用滑動：不用 ScrollView，
        // 擺錘高度彈性伸縮，其餘列固定緊湊高度。
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(6), dp(12), dp(8));
        root.setBackgroundColor(Color.WHITE);

        // 標題列：拍拍樂 + 版本/Changelog/授權同一列
        LinearLayout header = row();
        TextView title = label("拍拍樂", 21, true); title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        header.addView(title, fixedW(86, 30));
        TextView sub = label("Paipaile v1.1 (Changelog) (授權)", 11.5f, false);
        sub.setGravity(Gravity.END | Gravity.CENTER_VERTICAL); sub.setTextColor(Color.GRAY);
        sub.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showTextPage(); }
        });
        header.addView(sub, weightH(30));
        root.addView(header);

        // 擺錘：彈性高度，螢幕剩多少用多少
        pendulum = new PendulumView(this);
        root.addView(pendulum, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        dotsRow = row(); root.addView(dotsRow, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(36)));

        // BPM 列：大數字 + 術語/提示上下疊
        LinearLayout bpmRow = row();
        bpmText = label("90", 46, true); bpmText.setTextColor(BLUE);
        bpmText.setClickable(true);
        bpmText.setContentDescription("目前速度，點一下自行輸入 BPM");
        bpmText.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showBpmInput(); }
        });
        bpmRow.addView(bpmText, fixedW(120, 56));
        LinearLayout bpmSide = new LinearLayout(this);
        bpmSide.setOrientation(LinearLayout.VERTICAL);
        bpmSide.setGravity(Gravity.CENTER_VERTICAL);
        tempoText = label("", 15, true); tempoText.setGravity(Gravity.START);
        bpmSide.addView(tempoText);
        TextView bpmHint = label("點左邊數字可自行輸入速度", 12, false);
        bpmHint.setGravity(Gravity.START); bpmHint.setTextColor(Color.GRAY);
        bpmSide.addView(bpmHint);
        bpmRow.addView(bpmSide, weightH(56));
        root.addView(bpmRow);

        bpmBar = new SeekBar(this); bpmBar.setMax(240 - 30);
        bpmBar.setPadding(dp(8), dp(2), dp(8), dp(2));
        bpmBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser) { bpm = 30 + p; refreshBpm(); }
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) { save(); }
        });
        root.addView(bpmBar, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(34)));

        LinearLayout r1 = row();
        int[] deltas = {-5, -1, 1, 5};
        for (final int d : deltas) {
            Button b = btn((d > 0 ? "+" : "") + d);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { setBpm(bpm + d); }
            });
            r1.addView(b, weightH(40));
        }
        Button tap = btn("TAP 敲擊");
        tap.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { tapTempo(); }
        });
        r1.addView(tap, weightH(40));
        root.addView(r1);

        // 常用預設：標籤與提示同一列
        LinearLayout presetHead = row();
        TextView pl = label("常用預設", 14, true); pl.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        presetHead.addView(pl, fixedW(72, 24));
        TextView presetHint = label("點一下套用，長按存目前設定", 12, false);
        presetHint.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        presetHint.setTextColor(Color.GRAY);
        presetHead.addView(presetHint, weightH(24));
        root.addView(presetHead);
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout pr = row();
            for (int col = 0; col < 3; col++) {
                final int idx = rowIdx * 3 + col;
                Button b = btn("");
                b.setTextSize(13.5f); b.setSingleLine(false);
                b.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) { applyPreset(idx); }
                });
                b.setOnLongClickListener(new View.OnLongClickListener() {
                    public boolean onLongClick(View v) { savePreset(idx); return true; }
                });
                presetBtns.add(b); pr.addView(b, weightH(42));
            }
            root.addView(pr);
        }

        // 拍號：標籤與按鈕同一列
        LinearLayout r2 = row();
        TextView bl = label("拍號", 14, true); bl.setGravity(Gravity.CENTER);
        r2.addView(bl, fixedW(46, 40));
        int[] beatOpts = {2, 3, 4, 6};
        for (final int n : beatOpts) {
            Button b = btn(n + " 拍");
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { beats = n; save(); refreshAll(); restartIfPlaying(); }
            });
            beatBtns.add(b); r2.addView(b, weightH(40));
        }
        root.addView(r2);

        // 細分拍：標籤與按鈕同一列
        LinearLayout r3 = row();
        TextView sl = label("細分拍", 14, true); sl.setGravity(Gravity.CENTER);
        r3.addView(sl, fixedW(46, 40));
        String[] subNames = {"無", "二連音", "三連音", "四連音"};
        for (int i = 0; i < 4; i++) {
            final int n = i + 1;
            Button b = btn(subNames[i]);
            b.setTextSize(14);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { subdiv = n; save(); refreshAll(); restartIfPlaying(); }
            });
            subBtns.add(b); r3.addView(b, weightH(40));
        }
        root.addView(r3);

        LinearLayout r4 = row();
        accentBtn = btn(""); accentBtn.setTextSize(14);
        accentBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                accentMask = accentMask == 0 ? 1 : 0; save(); refreshAll();
            }
        });
        r4.addView(accentBtn, weightH(40));
        rampBtn = btn(""); rampBtn.setTextSize(14);
        rampBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                rampMode = (rampMode + 1) % 3; refreshAll();
            }
        });
        r4.addView(rampBtn, weightH(40));
        root.addView(r4);

        // 計時與漸快說明同一列
        LinearLayout infoRow = row();
        timerText = label("練習時間 00:00", 14, false);
        timerText.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        infoRow.addView(timerText, weightH(24));
        rampText = label("", 12, false); rampText.setTextColor(Color.GRAY);
        rampText.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        infoRow.addView(rampText, weightH(24));
        root.addView(infoRow);

        // 開始/停止 + 關閉同一列
        LinearLayout bottom = row();
        playBtn = btn("▶ 開始");
        playBtn.setTextSize(24);
        playBtn.setBackgroundColor(BLUE); playBtn.setTextColor(Color.WHITE);
        playBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { if (playing) stop(); else start(); }
        });
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(0, dp(58), 3f);
        pp.setMargins(dp(2), dp(4), dp(2), dp(2));
        bottom.addView(playBtn, pp);
        Button close = btn("關閉軟體");
        close.setTextSize(15);
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { stop(); finish(); }
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(58), 1f);
        cp.setMargins(dp(2), dp(4), dp(2), dp(2));
        bottom.addView(close, cp);
        root.addView(bottom);

        setContentView(root);
    }

    void showTextPage() {
        final android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this);
        b.setTitle("Changelog／授權");
        b.setMessage(readAsset("changelog.txt") + "\n\n" + readAsset("license.txt"));
        b.setPositiveButton("關閉", null);
        b.show();
    }
    String readAsset(String name) {
        try {
            java.io.InputStream in = getAssets().open(name);
            byte[] buf = new byte[in.available()]; int n = in.read(buf); in.close();
            return new String(buf, 0, n, "UTF-8");
        } catch (Exception e) { return ""; }
    }

    String tempoName(int b) {
        if (b < 40) return "Grave 莊板";
        if (b < 50) return "Largo 廣板";
        if (b < 66) return "Adagio 慢板";
        if (b < 76) return "Andante 行板";
        if (b < 108) return "Moderato 中板";
        if (b < 120) return "Allegretto 小快板";
        if (b < 156) return "Allegro 快板";
        if (b < 176) return "Vivace 活潑的快板";
        if (b < 200) return "Presto 急板";
        return "Prestissimo 最急板";
    }

    void setBpm(int v) {
        bpm = Math.max(30, Math.min(240, v));
        save(); refreshBpm();
    }

    void showBpmInput() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setText(String.valueOf(bpm));
        input.setSelectAllOnFocus(true);
        input.setGravity(Gravity.CENTER);
        input.setTextSize(28);
        input.setHint("30–240");
        int pad = dp(20);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, dp(8), pad, 0);
        box.addView(input);

        final android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
            .setTitle("輸入速度 BPM")
            .setMessage("可輸入 30–240")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("確定", null)
            .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            public void onShow(android.content.DialogInterface d) {
                input.requestFocus();
                input.selectAll();
                android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager)
                        getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(input,
                    android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                    .setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            String s = input.getText().toString().trim();
                            int value;
                            try { value = Integer.parseInt(s); }
                            catch (Exception e) {
                                input.setError("請輸入數字");
                                return;
                            }
                            if (value < 30 || value > 240) {
                                input.setError("請輸入 30–240");
                                input.selectAll();
                                return;
                            }
                            setBpm(value);
                            dialog.dismiss();
                        }
                    });
            }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int actionId,
                                          android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                        .performClick();
                    return true;
                }
                return false;
            }
        });
        dialog.show();
    }
    void refreshBpm() {
        bpmText.setText(String.valueOf(bpm));
        tempoText.setText("BPM・" + tempoName(bpm));
        bpmBar.setProgress(bpm - 30);
        refreshPresets();
    }

    // ---------- 常用預設 ----------
    String presetName(int i) { return prefs.getString("preset" + i + "_name", PRESET_NAMES[i]); }
    int presetBpm(int i) { return prefs.getInt("preset" + i + "_bpm", PRESET_BPM[i]); }
    int presetBeats(int i) { return prefs.getInt("preset" + i + "_beats", PRESET_BEATS[i]); }
    int presetSubdiv(int i) { return prefs.getInt("preset" + i + "_subdiv", 1); }
    int presetAccentMask(int i) {
        return prefs.contains("preset" + i + "_accentMask")
            ? AccentMask.sanitize(prefs.getInt("preset" + i + "_accentMask", 1))
            : AccentMask.defaultMask(prefs.getBoolean("preset" + i + "_accent", true));
    }
    int presetRamp(int i) { return prefs.getInt("preset" + i + "_ramp", 0); }

    void refreshPresets() {
        for (int i = 0; i < presetBtns.size(); i++) {
            Button b = presetBtns.get(i);
            b.setText(presetName(i) + "\n" + presetBpm(i) + "・" + presetBeats(i) + "拍");
            boolean match = bpm == presetBpm(i) && beats == presetBeats(i)
                && subdiv == presetSubdiv(i) && accentMask == presetAccentMask(i)
                && rampMode == presetRamp(i);
            styleToggle(b, match);
        }
    }
    void applyPreset(int i) {
        bpm = Math.max(30, Math.min(240, presetBpm(i)));
        beats = presetBeats(i); subdiv = presetSubdiv(i);
        accentMask = presetAccentMask(i); rampMode = presetRamp(i);
        save(); refreshAll(); restartIfPlaying();
        Toast.makeText(this, "已套用「" + presetName(i) + "」", Toast.LENGTH_SHORT).show();
    }
    void savePreset(int i) {
        prefs.edit()
            .putString("preset" + i + "_name", "我的" + (i + 1))
            .putInt("preset" + i + "_bpm", bpm)
            .putInt("preset" + i + "_beats", beats)
            .putInt("preset" + i + "_subdiv", subdiv)
            .putInt("preset" + i + "_accentMask", accentMask)
            .putBoolean("preset" + i + "_accent", accentMask != 0)
            .putInt("preset" + i + "_ramp", rampMode)
            .apply();
        refreshPresets();
        Toast.makeText(this, "已存到「我的" + (i + 1) + "」", Toast.LENGTH_SHORT).show();
    }
    void styleToggle(Button b, boolean on) {
        b.setBackgroundColor(on ? BLUE : LIGHT);
        b.setTextColor(on ? Color.WHITE : DARK);
    }
    void refreshAll() {
        refreshBpm();
        int[] beatOpts = {2, 3, 4, 6};
        for (int i = 0; i < beatBtns.size(); i++) styleToggle(beatBtns.get(i), beats == beatOpts[i]);
        for (int i = 0; i < subBtns.size(); i++) styleToggle(subBtns.get(i), subdiv == i + 1);
        String accLabel = "重音：" + AccentMask.label(accentMask, beats) + "（點拍點改）";
        accentBtn.setText(accLabel);
        accentBtn.setTextSize(accLabel.length() > 15 ? 11 : 13);
        styleToggle(accentBtn, accentMask != 0);
        rampBtn.setText(rampMode == 0 ? "自動漸快：關"
            : rampMode == 1 ? "漸快：每4小節+2" : "漸快：每8小節+2");
        styleToggle(rampBtn, rampMode != 0);
        rampText.setText(rampMode == 0 ? "" :
            "每 " + (rampMode == 1 ? 4 : 8) + " 小節 +2，最高 +40");
        rebuildDots(currentBeat);
    }
    void rebuildDots(int active) {
        currentBeat = active;
        dotsRow.removeAllViews();
        for (int i = 0; i < beats; i++) {
            final int beat = i;
            boolean acc = AccentMask.isAccent(accentMask, i);
            // 重音拍：橘色實心；一般拍：灰色空心；播放到的拍放大
            TextView d = label(acc || i == active ? "●" : "○", i == active ? 27 : 22, true);
            d.setTextColor(acc ? ORANGE : i == active ? BLUE : Color.LTGRAY);
            d.setPadding(dp(10), 0, dp(10), 0);
            d.setClickable(true);
            d.setContentDescription("第" + (i + 1) + "拍" + (acc ? "重音，點一下取消" : "，點一下設為重音"));
            d.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    accentMask = AccentMask.toggle(accentMask, beat);
                    save(); refreshAll();
                }
            });
            dotsRow.addView(d);
        }
    }

    void tapTempo() {
        long now = System.currentTimeMillis();
        if (!taps.isEmpty() && now - taps.get(taps.size() - 1) > 2000) taps.clear();
        taps.add(now);
        if (taps.size() > 6) taps.remove(0);
        if (taps.size() >= 2) {
            long span = taps.get(taps.size() - 1) - taps.get(0);
            int v = (int) Math.round(60000.0 * (taps.size() - 1) / span);
            setBpm(v);
        }
    }

    // ---------- engine ----------
    void restartIfPlaying() { if (playing) { stop(); start(); } }

    void start() {
        playing = true; threadRun = true; barCount = 0;
        rampTarget = Math.min(240, bpm + 40);
        playStartMs = System.currentTimeMillis();
        startNano = System.nanoTime();
        playBtn.setText("■ 停止");
        playBtn.setBackgroundColor(ORANGE);
        pendulum.setPlaying(true, startNano);
        tickTimer();
        thread = new Thread(new Runnable() { public void run() { loop(); } }, "metronome");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    void stop() {
        playing = false; threadRun = false;
        if (thread != null) { thread.interrupt(); thread = null; }
        handler.removeCallbacks(timerTick);
        if (playBtn != null) {
            playBtn.setText("▶ 開始"); playBtn.setBackgroundColor(BLUE);
        }
        if (pendulum != null) pendulum.setPlaying(false, 0);
        rebuildDots(-1);
    }

    final Runnable timerTick = new Runnable() {
        public void run() { tickTimer(); }
    };
    void tickTimer() {
        if (!playing) return;
        long sec = (System.currentTimeMillis() - playStartMs) / 1000;
        timerText.setText(String.format(Locale.US, "練習時間 %02d:%02d・第 %d 小節",
            sec / 60, sec % 60, barCount + 1));
        handler.postDelayed(timerTick, 500);
    }

    void loop() {
        long next = System.nanoTime();
        int beatInBar = 0;
        while (threadRun) {
            final int curBeat = beatInBar;
            final int curBpm = bpm;
            long beatNs = 60000000000L / curBpm;
            // main beat
            waitUntil(next);
            if (!threadRun) break;
            click(AccentMask.isAccent(accentMask, curBeat) ? sndAccent : sndNormal);
            handler.post(new Runnable() { public void run() { if (playing) rebuildDots(curBeat); } });
            // subdivisions
            for (int s = 1; s < subdiv && threadRun; s++) {
                waitUntil(next + beatNs * s / subdiv);
                if (threadRun) click(sndSub);
            }
            next += beatNs;
            // if badly behind (bpm changed etc.), resync
            long now = System.nanoTime();
            if (next < now - beatNs) next = now;
            beatInBar++;
            if (beatInBar >= beats) {
                beatInBar = 0; barCount++;
                if (rampMode != 0) {
                    int every = rampMode == 1 ? 4 : 8;
                    if (barCount % every == 0 && bpm < rampTarget) {
                        final int nb = Math.min(rampTarget, bpm + 2);
                        handler.post(new Runnable() { public void run() { setBpm(nb); } });
                    }
                }
            }
        }
    }

    void waitUntil(long targetNs) {
        while (threadRun) {
            long remain = targetNs - System.nanoTime();
            if (remain <= 0) return;
            if (remain > 3000000L) {
                try { Thread.sleep(Math.min(20, remain / 1000000 - 1)); }
                catch (InterruptedException e) { return; }
            } else {
                Thread.yield();
            }
        }
    }

    @Override protected void onResume() {
        super.onResume();
        // 回到前景再確認一次：使用時螢幕不熄滅
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    @Override protected void onPause() {
        super.onPause();
        // keep playing in background is not desired for practice app; stop to save battery
        if (playing) stop();
    }
    @Override protected void onDestroy() {
        stop();
        if (pool != null) pool.release();
        super.onDestroy();
    }

    // ---------- pendulum ----------
    class PendulumView extends View {
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Path body = new android.graphics.Path();
        final android.graphics.Path side = new android.graphics.Path();
        final android.graphics.Path inner = new android.graphics.Path();
        final android.graphics.Path lower = new android.graphics.Path();
        final RectF weightRect = new RectF();
        final RectF scaleRect = new RectF();
        boolean anim = false;
        long t0 = 0, stopAt = 0;
        float viewW = 0, viewH = 0;

        PendulumView(Context c) {
            super(c);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        }

        void setPlaying(boolean on, long start) {
            if (on) { anim = true; t0 = start; stopAt = 0; }
            else if (anim) { stopAt = System.nanoTime(); }
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            viewW = w; viewH = h;
        }

        float lerp(float a, float b, float t) { return a + (b - a) * t; }

        @Override protected void onDraw(Canvas cv) {
            float w = viewW > 0 ? viewW : getWidth();
            float h = viewH > 0 ? viewH : getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w / 2f;
            long now = System.nanoTime();

            // amplitude envelope: gentle start, smooth settle on stop
            double envelope = 0;
            double beatsElapsed = 0;
            if (anim) {
                beatsElapsed = Math.max(0, (now - t0) / 1e9 * bpm / 60.0);
                double startFade = Math.min(1.0, (now - t0) / 350000000.0);
                envelope = startFade * startFade * (3 - 2 * startFade);
                if (stopAt != 0) {
                    double k = Math.max(0, 1 - (now - stopAt) / 650000000.0);
                    envelope *= k * k;
                    if (k <= 0) { anim = false; stopAt = 0; envelope = 0; }
                }
            }
            // click lands at each swing extreme, like a real metronome
            double angle = -Math.cos(Math.PI * beatsElapsed) * 0.50 * envelope;
            double velocity = Math.abs(Math.sin(Math.PI * beatsElapsed)) * envelope;

            // Geometry follows the approved warm-wood mockup: a tall,
            // rounded trapezoid rather than stretching with a wide screen.
            float bodyH = h * 0.92f;
            float topY = h * 0.035f;
            float baseY = topY + bodyH;
            float halfBase = Math.min(w * 0.245f, bodyH * 0.43f);
            float halfTop = halfBase * 0.40f;
            float depth = Math.max(dp(5), halfBase * 0.10f);

            // pale-blue backdrop blobs (no leaves), as in the mockup
            fill.setShader(null);
            fill.setColor(Color.argb(72, 190, 222, 246));
            cv.drawOval(new RectF(cx - halfBase * 2.05f, h * 0.02f,
                cx + halfBase * 2.05f, h * 0.78f), fill);
            fill.setColor(Color.argb(54, 170, 210, 240));
            cv.drawOval(new RectF(cx - halfBase * 2.25f, h * 0.34f,
                cx + halfBase * 1.55f, h * 0.98f), fill);

            // soft ground shadow and little feet
            fill.setColor(Color.argb(42, 92, 62, 32));
            cv.drawOval(new RectF(cx - halfBase * 1.12f, baseY - dp(3),
                cx + halfBase * 1.12f, baseY + dp(8)), fill);
            fill.setColor(Color.rgb(48, 55, 62));
            cv.drawOval(new RectF(cx - halfBase * 0.78f, baseY - dp(2),
                cx - halfBase * 0.48f, baseY + dp(6)), fill);
            cv.drawOval(new RectF(cx + halfBase * 0.48f, baseY - dp(2),
                cx + halfBase * 0.78f, baseY + dp(6)), fill);

            // darker wooden side gives the body a little depth
            side.reset();
            side.moveTo(cx - halfTop, topY + dp(4));
            side.lineTo(cx - halfTop - depth, topY + dp(10));
            side.lineTo(cx - halfBase - depth, baseY - dp(7));
            side.lineTo(cx - halfBase, baseY - dp(3));
            side.close();
            fill.setColor(Color.rgb(166, 104, 38));
            cv.drawPath(side, fill);

            // warm wooden body
            float r = Math.min(dp(12), halfBase * 0.16f);
            body.reset();
            body.moveTo(cx - halfTop + r * 0.55f, topY);
            body.lineTo(cx + halfTop - r * 0.55f, topY);
            body.quadTo(cx + halfTop, topY, cx + halfTop + r * 0.35f, topY + r);
            body.lineTo(cx + halfBase - r * 0.45f, baseY - r * 0.65f);
            body.quadTo(cx + halfBase, baseY, cx + halfBase - r, baseY);
            body.lineTo(cx - halfBase + r, baseY);
            body.quadTo(cx - halfBase, baseY, cx - halfBase + r * 0.45f, baseY - r * 0.65f);
            body.lineTo(cx - halfTop - r * 0.35f, topY + r);
            body.quadTo(cx - halfTop, topY, cx - halfTop + r * 0.55f, topY);
            body.close();
            fill.setShader(new android.graphics.LinearGradient(
                cx - halfBase, topY, cx + halfBase, baseY,
                new int[]{Color.rgb(244, 194, 96), Color.rgb(226, 158, 62),
                    Color.rgb(196, 122, 42)},
                new float[]{0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            cv.drawPath(body, fill);
            fill.setShader(null);
            stroke.setColor(Color.rgb(143, 88, 31));
            stroke.setStrokeWidth(dp(1.6f));
            cv.drawPath(body, stroke);

            // subtle wood grain following both sloping sides
            stroke.setColor(Color.argb(66, 122, 72, 25));
            stroke.setStrokeWidth(dp(1));
            for (int i = 1; i <= 3; i++) {
                float t = i / 4f;
                float gxTop = lerp(cx - halfTop, cx + halfTop, t);
                float gxBase = lerp(cx - halfBase, cx + halfBase, t);
                // only near the exposed wooden frame, not across the panel
                if (i == 1 || i == 3) {
                    cv.drawLine(gxTop, topY + bodyH * 0.10f,
                        gxBase, baseY - bodyH * 0.08f, stroke);
                }
            }
            stroke.setColor(Color.argb(110, 255, 231, 170));
            stroke.setStrokeWidth(dp(2));
            cv.drawLine(cx - halfTop - r * 0.10f, topY + r,
                cx - halfBase + r * 0.58f, baseY - r * 0.75f, stroke);

            // dark inner panel
            float innerTopY = topY + bodyH * 0.075f;
            float innerBaseY = topY + bodyH * 0.735f;
            float innerHalfTop = halfTop * 0.82f;
            float innerHalfBase = halfBase * 0.80f;
            inner.reset();
            inner.moveTo(cx - innerHalfTop, innerTopY);
            inner.lineTo(cx + innerHalfTop, innerTopY);
            inner.lineTo(cx + innerHalfBase, innerBaseY);
            inner.lineTo(cx - innerHalfBase, innerBaseY);
            inner.close();
            fill.setShader(new android.graphics.LinearGradient(0, innerTopY, 0, innerBaseY,
                Color.rgb(43, 72, 91), Color.rgb(24, 47, 66),
                android.graphics.Shader.TileMode.CLAMP));
            cv.drawPath(inner, fill);
            fill.setShader(null);
            stroke.setColor(Color.argb(150, 112, 67, 27));
            stroke.setStrokeWidth(dp(1.2f));
            cv.drawPath(inner, stroke);

            // cream lower panel and round control knob
            float lowerTopY = innerBaseY;
            float lowerHalfTop = innerHalfBase;
            float lowerHalfBase = halfBase * 0.86f;
            lower.reset();
            lower.moveTo(cx - lowerHalfTop, lowerTopY);
            lower.lineTo(cx + lowerHalfTop, lowerTopY);
            lower.lineTo(cx + lowerHalfBase, baseY - bodyH * 0.045f);
            lower.lineTo(cx - lowerHalfBase, baseY - bodyH * 0.045f);
            lower.close();
            fill.setShader(new android.graphics.LinearGradient(0, lowerTopY, 0, baseY,
                Color.rgb(255, 246, 222), Color.rgb(244, 222, 184),
                android.graphics.Shader.TileMode.CLAMP));
            cv.drawPath(lower, fill);
            fill.setShader(null);
            float knobY = lerp(lowerTopY, baseY, 0.52f);
            float knobR = Math.max(dp(8), bodyH * 0.055f);
            fill.setColor(Color.argb(55, 92, 62, 32));
            cv.drawCircle(cx + dp(1.5f), knobY + dp(2), knobR, fill);
            fill.setColor(Color.rgb(35, 58, 76));
            cv.drawCircle(cx, knobY, knobR, fill);
            fill.setColor(Color.argb(150, 255, 255, 255));
            cv.drawCircle(cx - knobR * 0.32f, knobY - knobR * 0.34f, knobR * 0.22f, fill);

            // cream tempo scale plate in the centre
            float scaleW = Math.max(dp(25), halfBase * 0.34f);
            float scaleTop = innerTopY + bodyH * 0.025f;
            float scaleBottom = innerBaseY - bodyH * 0.018f;
            scaleRect.set(cx - scaleW / 2f, scaleTop, cx + scaleW / 2f, scaleBottom);
            fill.setColor(Color.argb(55, 20, 35, 48));
            cv.drawRoundRect(new RectF(scaleRect.left + dp(1.5f), scaleRect.top + dp(2),
                scaleRect.right + dp(1.5f), scaleRect.bottom + dp(2)),
                scaleW * 0.28f, scaleW * 0.28f, fill);
            fill.setShader(new android.graphics.LinearGradient(0, scaleTop, 0, scaleBottom,
                Color.rgb(255, 250, 235), Color.rgb(246, 231, 199),
                android.graphics.Shader.TileMode.CLAMP));
            cv.drawRoundRect(scaleRect, scaleW * 0.28f, scaleW * 0.28f, fill);
            fill.setShader(null);
            stroke.setColor(Color.rgb(174, 139, 92));
            stroke.setStrokeWidth(dp(1));
            cv.drawRoundRect(scaleRect, scaleW * 0.28f, scaleW * 0.28f, stroke);

            textPaint.setColor(Color.rgb(105, 82, 58));
            textPaint.setTextSize(Math.max(dp(7), bodyH * 0.038f));
            cv.drawText("208", cx, scaleTop + bodyH * 0.055f, textPaint);
            cv.drawText("40", cx, scaleBottom - bodyH * 0.025f, textPaint);
            stroke.setColor(Color.rgb(133, 108, 76));
            for (int i = 0; i < 9; i++) {
                float ty = lerp(scaleTop + bodyH * 0.105f,
                    scaleBottom - bodyH * 0.085f, i / 8f);
                float tickHalf = scaleW * (i % 2 == 0 ? 0.34f : 0.24f);
                stroke.setStrokeWidth(dp(i % 2 == 0 ? 1.2f : 0.9f));
                cv.drawLine(cx - tickHalf, ty, cx + tickHalf, ty, stroke);
            }

            float pivotY = scaleBottom - bodyH * 0.018f;
            float rodLen = bodyH * 0.66f;
            float weightDist = rodLen * 0.78f;

            // warm motion trail while swinging fast
            if (anim && velocity > 0.25) {
                for (int i = 1; i <= 3; i++) {
                    double trailAngle = angle - Math.signum(Math.sin(Math.PI * beatsElapsed))
                        * i * 0.035 * velocity;
                    float tx = cx + (float) (Math.sin(trailAngle) * weightDist);
                    float ty = pivotY - (float) (Math.cos(trailAngle) * weightDist);
                    fill.setColor(Color.argb(40 - i * 9, 226, 158, 62));
                    cv.drawCircle(tx, ty, dp(12 - i * 2), fill);
                }
            }

            // cream rod with a soft brown shadow; it extends past the weight
            float tipX = cx + (float) (Math.sin(angle) * rodLen);
            float tipY = pivotY - (float) (Math.cos(angle) * rodLen);
            float weightX = cx + (float) (Math.sin(angle) * weightDist);
            float weightY = pivotY - (float) (Math.cos(angle) * weightDist);
            stroke.setColor(Color.argb(92, 92, 62, 32));
            stroke.setStrokeWidth(dp(5));
            cv.drawLine(cx + dp(1.5f), pivotY + dp(1.5f),
                tipX + dp(1.5f), tipY + dp(1.5f), stroke);
            stroke.setColor(Color.rgb(255, 248, 230));
            stroke.setStrokeWidth(dp(3.4f));
            cv.drawLine(cx, pivotY, tipX, tipY, stroke);
            stroke.setColor(Color.argb(120, 166, 104, 38));
            stroke.setStrokeWidth(dp(0.9f));
            cv.drawLine(cx + dp(1), pivotY, tipX + dp(1), tipY, stroke);

            // golden sliding weight, turned with the rod
            cv.save();
            cv.translate(weightX, weightY);
            cv.rotate((float) Math.toDegrees(angle));
            float ww = Math.max(dp(15), halfBase * 0.20f);
            float wh = ww * 0.88f;
            weightRect.set(-ww, -wh, ww, wh);
            fill.setColor(Color.argb(55, 92, 62, 32));
            cv.drawRoundRect(new RectF(weightRect.left + dp(1.5f), weightRect.top + dp(2),
                weightRect.right + dp(1.5f), weightRect.bottom + dp(2)),
                dp(5), dp(5), fill);
            fill.setShader(new android.graphics.LinearGradient(0, -wh, 0, wh,
                Color.rgb(250, 205, 112), Color.rgb(218, 145, 51),
                android.graphics.Shader.TileMode.CLAMP));
            cv.drawRoundRect(weightRect, dp(5), dp(5), fill);
            fill.setShader(null);
            stroke.setColor(Color.rgb(143, 88, 31));
            stroke.setStrokeWidth(dp(1.2f));
            cv.drawRoundRect(weightRect, dp(5), dp(5), stroke);
            fill.setColor(Color.argb(125, 255, 255, 255));
            cv.drawRoundRect(new RectF(-ww * 0.72f, -wh * 0.78f,
                ww * 0.72f, -wh * 0.38f), dp(4), dp(4), fill);
            fill.setColor(Color.rgb(255, 248, 230));
            cv.drawCircle(0, wh * 0.28f, Math.max(dp(2.4f), ww * 0.16f), fill);
            cv.restore();

            // pivot cap
            fill.setColor(Color.rgb(35, 58, 76));
            cv.drawCircle(cx, pivotY, Math.max(dp(5), bodyH * 0.028f), fill);
            fill.setColor(Color.rgb(255, 248, 230));
            cv.drawCircle(cx, pivotY, Math.max(dp(2), bodyH * 0.011f), fill);

            if (anim) postInvalidateDelayed(16);
        }
    }

}
