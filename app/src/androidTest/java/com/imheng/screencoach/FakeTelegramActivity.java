package com.imheng.screencoach;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Person;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * Stands in for Telegram, which needs an account. It tells accessibility services the same things in the same way as the
 * source code of the official app: names, status, times, and messages that are drawn and not made of text views.
 */
public class FakeTelegramActivity extends Activity {
    static final String LONG = "This is a long message. ".repeat(12) + "It ends here.";
    private String chat;
    private boolean searching;
    private TextView result;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        showChats();
        notifyAboutNews();
    }

    @Override
    public void onBackPressed() {
        if (chat != null || searching) showChats(); else super.onBackPressed();
    }

    private void showChats() {
        chat = null;
        searching = false;
        LinearLayout column = column();
        TextView title = new TextView(this);
        title.setText("Telegram");
        EditText field = new EditText(this);
        field.setHint("Search Chats");
        field.setVisibility(View.GONE);
        Button search = button("Search");
        column.addView(title);
        column.addView(search);
        column.addView(field);
        ListView list = list(column);
        List<String> chats = List.of(
            "Dara. Received yesterday at 9:12. See you tomorrow",
            "Telegram. Verified. Received at 10:00. Login code: 12345. Do not give this code to anyone");
        fill(list, chats, 0);
        search.setOnClickListener(v -> {
            searching = true;
            search.setVisibility(View.GONE);
            field.setVisibility(View.VISIBLE);
        });
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable words) {
                // The answer of the server takes a moment.
                list.postDelayed(() -> {
                    List<String> found = new ArrayList<>();
                    for (String name : List.of("Dara, last seen recently", "Telegram, service notifications")) {
                        if (name.toLowerCase().contains(words.toString().toLowerCase())) found.add(name);
                    }
                    fill(list, found, 0);
                }, 700);
            }
        });
        list.setOnItemClickListener((parent, view, position, id) ->
            showChat(((String) parent.getItemAtPosition(position)).startsWith("Dara") ? "Dara" : "Telegram"));
        setContentView(column);
    }

    private void showChat(String name) {
        chat = name;
        LinearLayout column = column();
        TextView header = new TextView(this);
        header.setText(name);
        header.setTextSize(24);
        header.setContentDescription(name + "\n" + (name.equals("Dara") ? "last seen recently" : "service notifications"));
        result = new TextView(this);
        result.setText("Nothing sent");
        Button leave = button("Leave Group");
        leave.setOnClickListener(v -> result.setText("You left"));
        column.addView(header);
        column.addView(result);
        column.addView(leave);
        ListView list = list(column);
        list.setStackFromBottom(true);
        List<String> messages = new ArrayList<>();
        if (name.equals("Dara")) {
            for (int i = 1; i <= 40; i++) {
                String text = i == 38 ? LONG : i == 39 ? "ស្អែកជួបគ្នាម៉ោង ៩" : i == 37 ? "My bank code is 482913" : "Message " + i;
                messages.add(text + (i % 2 == 0 ? "\nSent at 10:45, Seen\n" : "\nReceived at 10:45\n"));
            }
        } else {
            messages.add("Login code: 12345. Do not give this code to anyone\nReceived at 10:00\n");
        }
        fill(list, messages, 230);
        list.setSelection(messages.size() - 1);
        EditText field = new EditText(this);
        field.setHint("Message");
        Button send = button("Send");
        send.setOnClickListener(v -> {
            result.setText("Sent to " + chat + ": " + field.getText());
            field.setText("");
        });
        column.addView(field);
        column.addView(send);
        setContentView(column);
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(24, 160, 24, 160);
        return column;
    }

    /** Like a picture with a description. */
    private Button button(String description) {
        Button button = new Button(this);
        button.setContentDescription(description);
        return button;
    }

    private ListView list(LinearLayout column) {
        ListView list = new ListView(this) {
            @Override
            public CharSequence getAccessibilityClassName() {
                return "androidx.recyclerview.widget.RecyclerView";
            }
        };
        column.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return list;
    }

    private void fill(ListView list, List<String> texts, int height) {
        list.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return texts.size(); }
            @Override public Object getItem(int i) { return texts.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View old, ViewGroup parent) { return new Cell(texts.get(i), height == 0 ? 180 : height); }
        });
    }

    /** Only drawn, so that nothing but the node provider knows the words, as in Telegram's ChatMessageCell. */
    private class Cell extends View {
        private final String text;
        private final int height;
        private final Paint paint = new Paint();

        Cell(String text, int height) {
            super(FakeTelegramActivity.this);
            this.text = text;
            this.height = height;
            paint.setTextSize(44);
        }

        @Override
        protected void onMeasure(int width, int unused) {
            setMeasuredDimension(MeasureSpec.getSize(width), height);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawText(text.replace('\n', ' '), 20, 80, paint);
        }

        @Override
        public AccessibilityNodeProvider getAccessibilityNodeProvider() {
            return new AccessibilityNodeProvider() {
                @Override
                public AccessibilityNodeInfo createAccessibilityNodeInfo(int id) {
                    AccessibilityNodeInfo info = AccessibilityNodeInfo.obtain(Cell.this);
                    onInitializeAccessibilityNodeInfo(info);
                    info.setText(text);
                    info.setEnabled(true);
                    info.setClickable(true);
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
                    return info;
                }

                @Override
                public boolean performAction(int id, int action, Bundle arguments) {
                    if (action != AccessibilityNodeInfo.ACTION_CLICK) return performAccessibilityAction(action, arguments);
                    ListView list = (ListView) getParent();
                    int position = list.getPositionForView(Cell.this);
                    return list.performItemClick(Cell.this, position, position);
                }
            };
        }
    }

    private void notifyAboutNews() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("news", "News", NotificationManager.IMPORTANCE_LOW));
        manager.notify(1, news(new Notification.MessagingStyle(new Person.Builder().setName("You").build())
            .setConversationTitle("Football").setGroupConversation(true)
            .addMessage("តើអ្នកមកទេ?", System.currentTimeMillis(), new Person.Builder().setName("Sokha").build())));
        manager.notify(2, news(new Notification.MessagingStyle(new Person.Builder().setName("You").build())
            .setConversationTitle("Telegram").setGroupConversation(true)
            .addMessage("Login code: 12345", System.currentTimeMillis(), new Person.Builder().setName("Telegram").build())));
    }

    private Notification news(Notification.MessagingStyle style) {
        return new Notification.Builder(this, "news").setSmallIcon(android.R.drawable.ic_dialog_email).setStyle(style).build();
    }
}
