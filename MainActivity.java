package com.example.shade;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int p = (int) (10 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(p, p, p, p);

        TextView t = new TextView(this);
        t.setTextSize(13);
        t.setText("1. Нажмите «Включить службу» и включите «Шторка уведомлений».\n"
                + "2. Свайп вниз от верхнего края экрана откроет шторку.\n"
                + "3. «Тест» отправит пробное уведомление.");
        root.addView(t);

        Button enable = new Button(this);
        enable.setText("Включить службу");
        enable.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Exception e) {
                Toast.makeText(this, "Экран спец. возможностей недоступен. "
                        + "Откройте его через Activity Launcher.", Toast.LENGTH_LONG).show();
            }
        });
        root.addView(enable);

        Button test = new Button(this);
        test.setText("Тест");
        test.setOnClickListener(v -> sendTest());
        root.addView(test);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    private void sendTest() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("test", "Тест",
                NotificationManager.IMPORTANCE_DEFAULT));
        Notification n = new Notification.Builder(this, "test")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Тестовое уведомление")
                .setContentText("Если вы видите это в шторке, всё работает")
                .build();
        nm.notify((int) (System.currentTimeMillis() % 100000), n);
    }
}
