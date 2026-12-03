package com.android.launcher3.folder;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.android.launcher3.Launcher;
import com.android.launcher3.Utilities;
import com.android.launcher3.celllayout.CellLayoutLayoutParams;
import com.android.launcher3.model.data.FolderInfo;

/**
 * HyperOS-style "Editar carpeta" dialog allowing the user to rename a folder
 * and pick from 7 desktop folder sizes (1x1, 3x1, 1x3, 2x2, 3x3, 4x2, 4x3).
 */
public class HyperFolderEditorDialog {

    private static final String[] LAYOUT_LABELS = {
            "1×1", "3×1", "1×3", "2×2", "3×3", "4×2", "4×3"
    };

    public static void show(Context context, FolderInfo info, View folderView) {
        if (info == null) return;

        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Utilities.dpToPx(20), Utilities.dpToPx(20),
                Utilities.dpToPx(20), Utilities.dpToPx(20));

        GradientDrawable rootBg = new GradientDrawable();
        rootBg.setColor(0xFF141519);
        rootBg.setCornerRadius(Utilities.dpToPx(24));
        root.setBackground(rootBg);

        // Header
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(context);
        title.setText("Editar carpeta");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        root.addView(header);

        // Folder name input
        EditText nameInput = new EditText(context);
        nameInput.setText(info.title != null ? info.title : "");
        nameInput.setHint("Nombre de la carpeta");
        nameInput.setHintTextColor(0x88FFFFFF);
        nameInput.setTextColor(Color.WHITE);
        nameInput.setSingleLine(true);
        nameInput.setPadding(Utilities.dpToPx(14), Utilities.dpToPx(12),
                Utilities.dpToPx(14), Utilities.dpToPx(12));
        GradientDrawable inputBg = new GradientDrawable();
        inputBg.setColor(0xFF23252C);
        inputBg.setCornerRadius(Utilities.dpToPx(14));
        nameInput.setBackground(inputBg);
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputLp.topMargin = Utilities.dpToPx(16);
        root.addView(nameInput, inputLp);

        // Size label
        TextView sizeLabel = new TextView(context);
        sizeLabel.setText("Tamaño");
        sizeLabel.setTextColor(0xAAFFFFFF);
        sizeLabel.setTextSize(14f);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = Utilities.dpToPx(18);
        labelLp.bottomMargin = Utilities.dpToPx(10);
        root.addView(sizeLabel, labelLp);

        // Horizontal size selector
        final int[] selectedLayout = { info.getFolderLayout() };
        HorizontalScrollView hsv = new HorizontalScrollView(context);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);

        TextView[] buttons = new TextView[LAYOUT_LABELS.length];
        Runnable refreshButtons = () -> {
            for (int i = 0; i < buttons.length; i++) {
                boolean sel = (i == selectedLayout[0]);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xFF23252C);
                bg.setCornerRadius(Utilities.dpToPx(16));
                if (sel) {
                    bg.setStroke(Utilities.dpToPx(2), 0xFF3B82F6);
                }
                buttons[i].setBackground(bg);
                buttons[i].setTextColor(sel ? 0xFF3B82F6 : Color.WHITE);
            }
        };

        for (int i = 0; i < LAYOUT_LABELS.length; i++) {
            final int idx = i;
            TextView btn = new TextView(context);
            btn.setText(LAYOUT_LABELS[i]);
            btn.setTextSize(15f);
            btn.setTypeface(null, android.graphics.Typeface.BOLD);
            btn.setGravity(Gravity.CENTER);
            btn.setOnClickListener(v -> {
                selectedLayout[0] = idx;
                refreshButtons.run();
            });
            buttons[i] = btn;
            LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                    Utilities.dpToPx(64), Utilities.dpToPx(64));
            btnLp.rightMargin = Utilities.dpToPx(10);
            row.addView(btn, btnLp);
        }
        refreshButtons.run();
        hsv.addView(row);
        root.addView(hsv);

        // Action buttons
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = Utilities.dpToPx(20);

        TextView cancelBtn = new TextView(context);
        cancelBtn.setText("Cancelar");
        cancelBtn.setTextColor(0xAAFFFFFF);
        cancelBtn.setTextSize(15f);
        cancelBtn.setPadding(Utilities.dpToPx(16), Utilities.dpToPx(10),
                Utilities.dpToPx(16), Utilities.dpToPx(10));
        cancelBtn.setOnClickListener(v -> dialog.dismiss());
        actions.addView(cancelBtn);

        TextView saveBtn = new TextView(context);
        saveBtn.setText("Aplicar");
        saveBtn.setTextColor(0xFF3B82F6);
        saveBtn.setTextSize(15f);
        saveBtn.setTypeface(null, android.graphics.Typeface.BOLD);
        saveBtn.setPadding(Utilities.dpToPx(16), Utilities.dpToPx(10),
                Utilities.dpToPx(16), Utilities.dpToPx(10));
        saveBtn.setOnClickListener(v -> {
            String newTitle = nameInput.getText().toString().trim();
            if (!newTitle.isEmpty()) {
                info.setTitle(newTitle, null);
            }
            com.android.launcher3.CellLayout cellLayout = null;
            if (folderView != null && folderView.getParent() != null
                    && folderView.getParent().getParent() instanceof com.android.launcher3.CellLayout cl) {
                cellLayout = cl;
                cellLayout.markCellsAsUnoccupiedForView(folderView);
            }

            info.setFolderLayout(selectedLayout[0]);

            if (folderView != null && folderView.getLayoutParams() instanceof CellLayoutLayoutParams lp) {
                lp.cellHSpan = info.spanX;
                lp.cellVSpan = info.spanY;
                if (cellLayout != null) {
                    cellLayout.markCellsAsOccupiedForView(folderView);
                }
                folderView.requestLayout();
                folderView.invalidate();
            }

            Launcher launcher = Launcher.getLauncher(context);
            launcher.getModelWriter().updateItemInDatabase(info);
            dialog.dismiss();
        });
        actions.addView(saveBtn);

        root.addView(actions, actionsLp);
        dialog.setContentView(root);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }
        dialog.show();
    }
}
