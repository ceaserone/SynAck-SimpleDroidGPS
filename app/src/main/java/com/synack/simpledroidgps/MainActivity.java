package com.synack.simpledroidgps;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.location.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

public class MainActivity extends Activity implements LocationListener {
    static final int MINT = 0xff49f4ce, INK = 0xff08111e, GRAY = 0xffaac0d4;
    LocationManager gps;
    Button action, unit;
    TextView status, peakValue;
    float peak = -1;
    boolean newTrip;
    Dial dial;
    boolean active, metric, visible, requesting, listening;
    float speed = -1;
    long fixTime;
    final Runnable stale = () -> clearSpeed("Waiting for GPS signal");

    int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        gps = getSystemService(LocationManager.class);
        metric = getPreferences(0).getBoolean("metric", false);
        if (state != null) {
            peak = state.getFloat("peak", -1);
            newTrip = state.getBoolean("newTrip");
            active = state.getBoolean("active");
            requesting = state.getBoolean("requesting");
            speed = state.getFloat("speed", -1);
            fixTime = state.getLong("time");
        }
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.setBackgroundColor(INK);
        root.setOnApplyWindowInsetsListener((v, i) -> {
            int p = dp(14);
            v.setPadding(p+i.getSystemWindowInsetLeft(), p+i.getSystemWindowInsetTop(),
                    p+i.getSystemWindowInsetRight(), p+i.getSystemWindowInsetBottom());
            return i;
        });
        dial = new Dial();
        root.addView(dial, new LinearLayout.LayoutParams(wide ? 0 : -1, wide ? -1 : 0, 1));
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setGravity(Gravity.CENTER);
        root.addView(controls, new LinearLayout.LayoutParams(wide ? 0 : -1, wide ? -1 : -2, wide ? .76f : 0));
        TextView brand = new TextView(this);
        brand.setText("SYNACK  /  GPS");
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setLetterSpacing(.18f);
        brand.setTextColor(MINT);
        brand.setGravity(Gravity.CENTER);
        controls.addView(brand, -1, dp(26));
        status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setTextColor(GRAY);
        controls.addView(status, -1, dp(wide ? 34 : 44));
        unit = new Button(this);
        action = new Button(this);
        for (Button b : new Button[]{unit, action}) {
            b.setAllCaps(false);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(wide ? 48 : 54));
            lp.topMargin = dp(8);
            controls.addView(b, lp);
        }
        LinearLayout footer = new LinearLayout(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = new TextView(this);
        label.setText("Top speed this trip");
        label.setTextColor(GRAY);
        peakValue = new TextView(this);
        peakValue.setTextColor(MINT);
        peakValue.setTypeface(Typeface.DEFAULT_BOLD);
        peakValue.setTextSize(17);
        footer.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        footer.addView(peakValue);
        controls.addView(footer, -1, dp(wide ? 40 : 48));
        unit.setOnClickListener(v -> {
            metric = !metric;
            getPreferences(0).edit().putBoolean("metric", metric).apply();
            render();
        });
        action.setOnClickListener(v -> {
            if (active) { stop("Stopped"); return; }
            newTrip = true;
            active = true;
            if (precise()) begin();
            else {
                requesting = true;
                requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION}, 7);
            }
        });
        status.setText("Ready");
        setContentView(root);
        render();
    }

    boolean precise() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (code != 7) return;
        requesting = false;
        if (precise()) { begin(); return; }
        stop("Precise location required");
        new AlertDialog.Builder(this).setMessage("To measure GPS speed, allow Location while using the app and turn on Precise location. Then tap Start Speedometer.")
            .setPositiveButton("App settings", (d, w) -> startActivity(new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))))
            .setNegativeButton("Cancel", null).show();
    }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        if (active && !requesting) begin();
    }

    @Override protected void onPause() {
        visible = false;
        detachGps();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putFloat("peak", peak);
        out.putBoolean("newTrip", newTrip);
        out.putBoolean("active", active);
        out.putBoolean("requesting", requesting);
        out.putFloat("speed", speed);
        out.putLong("time", fixTime);
    }

    void begin() {
        if (!visible || listening || !active) return;
        if (!precise()) { stop("Precise location required"); return; }
        try {
            if (!gps.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                stop("GPS is off");
                new AlertDialog.Builder(this).setMessage("Enable Location, then tap Start Speedometer.")
                    .setPositiveButton("Location settings", (d,w) -> startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
                    .setNegativeButton("Cancel", null).show();
                return;
            }
            gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, this);
            if (newTrip) {
                peak = -1;
                fixTime = 0;
                newTrip = false;
            }
            listening = true;
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            long remaining = 5000 - (SystemClock.elapsedRealtime() - fixTime);
            if (speed < 0 || remaining <= 0) clearSpeed("Waiting for GPS signal");
            else {
                status.setText("GPS connected");
                dial.postDelayed(stale, remaining);
                render();
            }
        } catch (SecurityException | IllegalArgumentException e) { stop("GPS unavailable"); }
    }

    void detachGps() {
        dial.removeCallbacks(stale);
        if (listening) gps.removeUpdates(this);
        listening = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    void stop(String message) {
        active = false;
        detachGps();
        clearSpeed(message);
    }

    void clearSpeed(String message) {
        speed = -1;
        status.setText(message);
        render();
    }

    @Override public void onLocationChanged(Location l) {
        if (!listening) return;
        long time = l.getElapsedRealtimeNanos() / 1000000L;
        long age = SystemClock.elapsedRealtime() - time;
        if (age >= 5000 || time < fixTime) return;
        fixTime = time;
        dial.removeCallbacks(stale);
        dial.postDelayed(stale, 5000 - age);
        if (!l.hasSpeed()) { clearSpeed("Waiting for GPS speed"); return; }
        speed = l.getSpeed();
        peak = Math.max(peak, speed);
        status.setText("GPS connected");
        render();
    }

    @Override public void onProviderDisabled(String provider) { if (listening) stop("GPS is off"); }
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onStatusChanged(String p, int s, Bundle b) {}

    void render() {
        peakValue.setText(peak < 0 ? "—" : Math.round(peak * (metric ? 3.6f : 2.2369363f))
                + (metric ? " km/h" : " MPH"));
        action.setText(active ? "Stop" : "Start Speedometer");
        action.setTextColor(INK);
        unit.setText(metric ? "Switch to MPH" : "Switch to km/h");
        unit.setTextColor(Color.WHITE);
        for (Button b : new Button[]{action, unit}) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(16));
            bg.setColor(b == unit ? 0xff18293c : active ? 0xffffa585 : MINT);
            b.setBackground(bg);
        }
        dial.setContentDescription(speed < 0 ? "No speed reading" : reading() + (metric ? " km/h" : " MPH"));
        dial.invalidate();
    }

    int reading() { return Math.round(speed * (metric ? 3.6f : 2.2369363f)); }

    class Dial extends View {
        final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        Dial() { super(MainActivity.this); }
        @Override protected void onDraw(Canvas c) {
            float scale = Math.min(getWidth()/360f, getHeight()/320f);
            c.translate(getWidth()/2f, getHeight()/2f + 12*scale);
            c.scale(scale, scale);
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeWidth(12);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setColor(0xff203248);
            c.drawArc(-154,-154,154,154,140,260,false,pen);
            float progress = Math.min(1f, Math.max(0,reading())/(metric ? 240f : 150f));
            pen.setColor(MINT);
            c.drawArc(-154,-154,154,154,140,260*progress,false,pen);
            for (int i=0; i<=60; i++) {
                c.save();
                c.rotate(230 + 260*i/60f);
                pen.setStrokeWidth(i%5==0 ? 3 : 1);
                pen.setColor(i<=progress*60 && speed>=0 ? MINT : 0xff566d85);
                c.drawLine(0,-136,0,i%5==0 ? -124 : -131,pen);
                c.restore();
            }
            pen.setStyle(Paint.Style.FILL);
            pen.setTextAlign(Paint.Align.CENTER);
            pen.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
            pen.setTextSize(114);
            pen.setColor(speed<0 ? GRAY : Color.WHITE);
            c.drawText(speed<0 ? "– –" : String.valueOf(reading()),0,30,pen);
            pen.setTextSize(23);
            pen.setColor(MINT);
            c.drawText(metric ? "km/h" : "MPH",0,72,pen);
        }
    }
}
