package com.imheng.screencoach;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** An ordinary app for Claude to use in the test: a field, a harmless button, a serious button and a long list. */
public class PracticeActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(24, 160, 24, 24);
        TextView result = new TextView(this);
        result.setText("Practice app");
        EditText field = new EditText(this);
        field.setHint("Your message");
        EditText secret = new EditText(this);
        secret.setHint("Password");
        secret.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secret.setText("hunter2");
        Button next = new Button(this);
        next.setText("Next page");
        next.setOnClickListener(v -> result.setText("Next page was tapped"));
        Button send = new Button(this);
        send.setText("Send");
        send.setOnClickListener(v -> result.setText("Sent: " + field.getText()));
        for (android.view.View v : new android.view.View[] {result, field, secret, next, send}) column.addView(v);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 1; i <= 60; i++) {
            TextView line = new TextView(this);
            line.setText("Line " + i);
            line.setTextSize(24);
            line.setGravity(Gravity.CENTER);
            list.addView(line);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        column.addView(scroll);
        setContentView(column);
    }
}
