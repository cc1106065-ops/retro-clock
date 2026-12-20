package com.retroclock.app;

import android.content.Context;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Cyber PC Monitor + Wireless Media/Volume/BossKey + PC Clipboard History Pool for Android 2.3.5
 */
public final class ToolboxView extends LinearLayout {
    private final PcRemoteHub hub;
    private final Context ctx;
    private final TextView lblCpu;
    private final TextView lblRam;
    private final ProgressBar barCpu;
    private final ProgressBar barRam;
    private final LinearLayout clipListLayout;
    private final List<String> clipHistory = new ArrayList<String>();

    public ToolboxView(final Context context, final PcRemoteHub hub) {
        super(context);
        this.ctx = context;
        this.hub = hub;
        setOrientation(VERTICAL);
        setBackgroundColor(0xFF090E1A);
        setPadding(6, 5, 6, 5);

        // 1. Cyber PC Hardware Monitor (CPU & RAM)
        LinearLayout monitorBox = new LinearLayout(context);
        monitorBox.setOrientation(VERTICAL);
        monitorBox.setBackgroundColor(0xFF111827);
        monitorBox.setPadding(8, 6, 8, 6);

        lblCpu = new TextView(context);
        lblCpu.setText("电脑 CPU: --%");
        lblCpu.setTextColor(0xFF38BDF8);
        lblCpu.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        monitorBox.addView(lblCpu);

        barCpu = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        barCpu.setMax(100);
        barCpu.setProgress(0);
        monitorBox.addView(barCpu, new LayoutParams(LayoutParams.MATCH_PARENT, 10));

        lblRam = new TextView(context);
        lblRam.setText("电脑 内存: --%");
        lblRam.setTextColor(0xFF34D399);
        lblRam.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LayoutParams ramLblLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        ramLblLp.topMargin = 4;
        monitorBox.addView(lblRam, ramLblLp);

        barRam = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        barRam.setMax(100);
        barRam.setProgress(0);
        monitorBox.addView(barRam, new LayoutParams(LayoutParams.MATCH_PARENT, 10));

        addView(monitorBox, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // 2. Wireless Media / Volume / Boss Key Console
        LinearLayout mediaRow1 = new LinearLayout(context);
        mediaRow1.setOrientation(HORIZONTAL);
        mediaRow1.addView(makeCmdBtn("上一首", "MEDIA_PREV", 0xFF1E293B), weightLp());
        mediaRow1.addView(makeCmdBtn("播/停", "MEDIA_PLAY_PAUSE", 0xFF0284C7), weightLp());
        mediaRow1.addView(makeCmdBtn("下一首", "MEDIA_NEXT", 0xFF1E293B), weightLp());
        mediaRow1.addView(makeCmdBtn("静音", "VOL_MUTE", 0xFF7C3AED), weightLp());
        LayoutParams mr1 = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        mr1.topMargin = 5;
        addView(mediaRow1, mr1);

        LinearLayout mediaRow2 = new LinearLayout(context);
        mediaRow2.setOrientation(HORIZONTAL);
        mediaRow2.addView(makeCmdBtn("音量 -", "VOL_DOWN", 0xFF334155), weightLp());
        mediaRow2.addView(makeCmdBtn("音量 +", "VOL_UP", 0xFF334155), weightLp());
        mediaRow2.addView(makeCmdBtn("老板键", "BOSS_KEY", 0xFFD97706), weightLp());
        Button btnLock = makeBtn("锁屏", 0xFFB91C1C);
        btnLock.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) { hub.sendSysCmd("LOCK_PC"); }
        });
        mediaRow2.addView(btnLock, weightLp());
        LayoutParams mr2 = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        mr2.topMargin = 4;
        addView(mediaRow2, mr2);

        // 3. Live PC Clipboard History Pool
        TextView clipTitle = new TextView(context);
        clipTitle.setText("电脑剪贴板历史（点任意一条直接粘回电脑）");
        clipTitle.setTextColor(0xFF94A3B8);
        clipTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        LayoutParams ctLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        ctLp.topMargin = 6;
        ctLp.bottomMargin = 3;
        addView(clipTitle, ctLp);

        ScrollView scroll = new ScrollView(context);
        scroll.setBackgroundColor(0xFF111827);
        clipListLayout = new LinearLayout(context);
        clipListLayout.setOrientation(VERTICAL);
        clipListLayout.setPadding(4, 4, 4, 4);
        scroll.addView(clipListLayout, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        renderClipHistory();
    }

    public void updatePcStats(int cpuPct, int ramPct) {
        if (cpuPct < 0) cpuPct = 0;
        if (cpuPct > 100) cpuPct = 100;
        if (ramPct < 0) ramPct = 0;
        if (ramPct > 100) ramPct = 100;
        lblCpu.setText("电脑 CPU: " + cpuPct + "%");
        barCpu.setProgress(cpuPct);
        lblRam.setText("电脑 内存: " + ramPct + "%");
        barRam.setProgress(ramPct);
    }

    public void addClipboardEntry(String text) {
        if (text == null) return;
        String trimmed = text.trim();
        if (trimmed.length() == 0) return;
        clipHistory.remove(trimmed);
        clipHistory.add(0, trimmed);
        while (clipHistory.size() > 10) {
            clipHistory.remove(clipHistory.size() - 1);
        }
        renderClipHistory();
    }

    private void renderClipHistory() {
        clipListLayout.removeAllViews();
        if (clipHistory.isEmpty()) {
            TextView empty = new TextView(ctx);
            empty.setText("在电脑上 Ctrl+C 复制文字后会自动出现在这里...");
            empty.setTextColor(0xFF64748B);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            empty.setPadding(6, 12, 6, 12);
            clipListLayout.addView(empty);
            return;
        }
        for (int i = 0; i < clipHistory.size(); i++) {
            final String item = clipHistory.get(i);
            String preview = item.replace('\n', ' ');
            if (preview.length() > 38) preview = preview.substring(0, 38) + "...";
            Button b = new Button(ctx);
            b.setText((i + 1) + ". " + preview);
            b.setTextColor(0xFFE2E8F0);
            b.setBackgroundColor(0xFF1E293B);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            b.setPadding(8, 7, 8, 7);
            b.setMinHeight(0);
            b.setMinimumHeight(0);
            b.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    hub.sendPasteText(item);
                    Toast.makeText(ctx, "已粘贴到电脑", Toast.LENGTH_SHORT).show();
                }
            });
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = 3;
            clipListLayout.addView(b, lp);
        }
    }

    private LayoutParams weightLp() {
        LayoutParams lp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = 2;
        lp.rightMargin = 2;
        return lp;
    }

    private Button makeCmdBtn(String label, final String code, int bgColor) {
        Button b = makeBtn(label, bgColor);
        b.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) { hub.sendSpecialKey(code); }
        });
        return b;
    }

    private Button makeBtn(String label, int bgColor) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(0xFFF8FAFC);
        b.setBackgroundColor(bgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        b.setPadding(2, 8, 2, 8);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        return b;
    }
}
