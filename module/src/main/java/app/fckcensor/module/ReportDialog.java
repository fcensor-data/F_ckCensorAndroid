package app.fckcensor.module;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.Consumer;

final class ReportDialog {
    private ReportDialog() {}

    static void show(Activity activity, String title, Consumer<String> send) {
        boolean night = (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        int surface = night ? 0xff222526 : 0xfffafcfc;
        int text = night ? 0xfff0f3f2 : 0xff182120;
        int muted = night ? 0xffb3bfbc : 0xff52615e;
        int field = night ? 0xff303634 : 0xffeaf1ef;
        int accent = night ? 0xffa4ded1 : 0xff20675b;

        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        int inset = dp(activity, 24);
        form.setPadding(inset, inset, inset, dp(activity, 16));
        form.setFocusableInTouchMode(true);

        TextView heading = new TextView(activity);
        heading.setText(title);
        heading.setTextColor(text);
        heading.setTextSize(22);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        form.addView(heading);

        EditText comment = new EditText(activity);
        comment.setHint("Укажи, где слышна цензура");
        comment.setTextColor(text);
        comment.setHintTextColor(muted);
        comment.setTextSize(16);
        comment.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        comment.setFilters(new InputFilter[]{new InputFilter.LengthFilter(500)});
        comment.setGravity(Gravity.TOP | Gravity.START);
        comment.setMinLines(2);
        comment.setMaxLines(5);
        int padding = dp(activity, 14);
        comment.setPadding(padding, padding, padding, padding);
        comment.setBackground(shape(activity, field, 12));
        LinearLayout.LayoutParams commentParams = new LinearLayout.LayoutParams(-1, -2);
        commentParams.topMargin = dp(activity, 16);
        form.addView(comment, commentParams);

        LinearLayout actions = new LinearLayout(activity);
        actions.setGravity(Gravity.END);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(-1, -2);
        actionsParams.topMargin = dp(activity, 16);
        form.addView(actions, actionsParams);
        Button cancel = button(activity, "Отмена", accent, field);
        Button submit = button(activity, "Отправить", night ? 0xff15352e : Color.WHITE, accent);
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(-2, -2);
        cancelParams.setMarginEnd(dp(activity, 8));
        actions.addView(cancel, cancelParams);
        actions.addView(submit, new LinearLayout.LayoutParams(-2, -2));
        cancel.setOnClickListener(v -> dialog.dismiss());
        submit.setOnClickListener(v -> {
            String message = comment.getText().toString().trim();
            dialog.dismiss();
            send.accept(message);
        });

        ScrollView scroll = new ScrollView(activity);
        scroll.setBackground(shape(activity, surface, 24));
        scroll.setClipToOutline(true);
        scroll.addView(form);
        dialog.setContentView(scroll);
        dialog.setCanceledOnTouchOutside(true);
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.52f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        form.requestFocus();
        dialog.show();
        int screenWidth = dp(activity, activity.getResources().getConfiguration().screenWidthDp);
        window.setLayout(Math.min(screenWidth - dp(activity, 40), dp(activity, 440)), -2);
    }

    private static Button button(Activity activity, String label, int text, int background) {
        Button button = new Button(activity);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(text);
        button.setTextSize(14);
        button.setMinimumHeight(dp(activity, 48));
        button.setPadding(dp(activity, 14), 0, dp(activity, 14), 0);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000),
                shape(activity, background, 24), null));
        return button;
    }

    private static GradientDrawable shape(Activity activity, int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(activity, radius));
        return shape;
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
