package com.devicerecovery.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final int PICK_FILE = 1;
    private static final int MAX_SIZE = 64 * 1024 * 1024;
    private static final Pattern IPV4 = Pattern.compile(
            "((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)");

    private EditText ipField;
    private Button pickButton;
    private Button uploadButton;
    private TextView fileInfo;
    private ProgressBar progressBar;
    private TextView titleView;
    private TextView backButton;
    private TextView scanStatus;
    private TextView deviceName;
    private TextView deviceDetails;
    private TextView percentView;
    private TextView resultView;
    private LinearLayout deviceList;
    private View listScreen;
    private View recoveryScreen;
    private View resultCard;

    private byte[] firmware;
    private String firmwareName;
    private volatile boolean busy;
    private Thread scanner;
    private String shownDevices = "";

    /** A device stays listed for a while after its last answer, so the list does not flicker. */
    private static final long KEEP_MILLIS = 10_000;
    private final Map<String, Discovery.Device> devices = new LinkedHashMap<>();
    private final Map<String, Long> lastSeen = new LinkedHashMap<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFF0A2E5C);
        setContentView(R.layout.activity_main);
        ipField = (EditText) findViewById(R.id.ip);
        pickButton = (Button) findViewById(R.id.pick);
        uploadButton = (Button) findViewById(R.id.upload);
        fileInfo = (TextView) findViewById(R.id.fileInfo);
        progressBar = (ProgressBar) findViewById(R.id.progress);
        titleView = (TextView) findViewById(R.id.title);
        backButton = (TextView) findViewById(R.id.back);
        scanStatus = (TextView) findViewById(R.id.scanStatus);
        deviceName = (TextView) findViewById(R.id.deviceName);
        deviceDetails = (TextView) findViewById(R.id.deviceDetails);
        percentView = (TextView) findViewById(R.id.percent);
        resultView = (TextView) findViewById(R.id.result);
        deviceList = (LinearLayout) findViewById(R.id.devices);
        listScreen = findViewById(R.id.listScreen);
        recoveryScreen = findViewById(R.id.recoveryScreen);
        resultCard = findViewById(R.id.resultCard);

        findViewById(R.id.manual).setOnClickListener(v -> openRecovery(null));
        backButton.setOnClickListener(v -> onBackPressed());
        pickButton.setOnClickListener(v -> pickFile());
        uploadButton.setOnClickListener(v -> confirmUpload());
    }

    @Override
    protected void onResume() {
        super.onResume();
        scanner = new Thread(this::scanLoop);
        scanner.start();
    }

    @Override
    protected void onPause() {
        scanner.interrupt();
        scanner = null;
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (busy) {
            Toast.makeText(this, "انتظر حتى تنتهي العملية", Toast.LENGTH_SHORT).show();
        } else if (recoveryScreen.getVisibility() == View.VISIBLE) {
            showList();
        } else {
            super.onBackPressed();
        }
    }

    private void pickFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, PICK_FILE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent result) {
        if (requestCode != PICK_FILE || resultCode != RESULT_OK || result == null) {
            return;
        }
        Uri uri = result.getData();
        firmware = null;
        setBusy(true);
        fileInfo.setText("جاري قراءة الملف...");
        new Thread(() -> {
            try {
                String name = displayName(uri);
                byte[] data = read(uri);
                String hash = sha256(data);
                runOnUiThread(() -> {
                    firmware = data;
                    firmwareName = name;
                    fileInfo.setText(name + "\nالحجم: " + data.length + " بايت\nSHA-256: " + hash);
                    setBusy(false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    fileInfo.setText("تعذرت قراءة الملف: " + e.getMessage());
                    setBusy(false);
                });
            }
        }).start();
    }

    private String displayName(Uri uri) {
        String name = null;
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) {
                    name = cursor.getString(column);
                }
            }
        }
        return name != null ? name : "firmware.bin";
    }

    private byte[] read(Uri uri) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("لا يمكن فتح الملف");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[65536];
            int count;
            while ((count = in.read(buffer)) != -1) {
                out.write(buffer, 0, count);
                if (out.size() > MAX_SIZE) {
                    throw new IOException("الملف أكبر من 64MB");
                }
            }
            if (out.size() == 0) {
                throw new IOException("الملف فارغ");
            }
            return out.toByteArray();
        }
    }

    private static String sha256(byte[] data) throws Exception {
        StringBuilder hex = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) {
            hex.append(String.format("%02x", b & 0xFF));
        }
        return hex.toString();
    }

    private String deviceIp() {
        String ip = ipField.getText().toString().trim();
        if (!IPV4.matcher(ip).matches()) {
            ipField.setError("عنوان غير صحيح");
            return null;
        }
        return ip;
    }

    /**
     * Creates a socket that goes out through the network the device is on. Without this,
     * Android may send packets over mobile data because the local link has no internet.
     */
    private DatagramSocket openSocket(InetAddress device) throws IOException {
        ConnectivityManager manager =
                (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        for (Network network : manager.getAllNetworks()) {
            LinkProperties properties = manager.getLinkProperties(network);
            if (properties == null) {
                continue;
            }
            for (LinkAddress address : properties.getLinkAddresses()) {
                if (sameSubnet(address.getAddress(), device, address.getPrefixLength())) {
                    DatagramSocket socket = new DatagramSocket();
                    try {
                        network.bindSocket(socket);
                    } catch (IOException e) {
                        socket.close();
                        throw e;
                    }
                    return socket;
                }
            }
        }
        // Interfaces that Android does not list as networks (hotspot, some USB adapters).
        for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            for (InterfaceAddress address : nic.getInterfaceAddresses()) {
                if (sameSubnet(address.getAddress(), device, address.getNetworkPrefixLength())) {
                    return new DatagramSocket();
                }
            }
        }
        throw new IOException("الهاتف ليس في نفس شبكة الجهاز. اضبط IP ثابت مثل 192.168.1.254");
    }

    private static boolean sameSubnet(InetAddress local, InetAddress remote, int prefix) {
        if (!(local instanceof Inet4Address) || prefix <= 0 || prefix > 32) {
            return false;
        }
        byte[] a = local.getAddress();
        byte[] b = remote.getAddress();
        for (int bit = 0; bit < prefix; bit++) {
            int mask = 0x80 >> (bit % 8);
            if ((a[bit / 8] & mask) != (b[bit / 8] & mask)) {
                return false;
            }
        }
        return true;
    }

    /** Looks for devices every few seconds while the app is on screen. */
    private void scanLoop() {
        while (!Thread.currentThread().isInterrupted()) {
            if (!busy) {
                List<Discovery.Device> found = new ArrayList<>();
                String error = null;
                try {
                    found = scanAll();
                } catch (Exception e) {
                    error = e.getMessage();
                }
                List<Discovery.Device> result = found;
                String problem = error;
                runOnUiThread(() -> showDevices(result, problem));
            }
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** Broadcasts on every local IPv4 network the phone is connected to. */
    private List<Discovery.Device> scanAll() throws IOException {
        List<Discovery.Device> found = new ArrayList<>();
        for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!nic.isUp() || nic.isLoopback()) {
                continue;
            }
            for (InterfaceAddress address : nic.getInterfaceAddresses()) {
                InetAddress broadcast = address.getBroadcast();
                if (!(address.getAddress() instanceof Inet4Address) || broadcast == null) {
                    continue;
                }
                List<InetAddress> targets = new ArrayList<>();
                targets.add(broadcast);
                targets.add(InetAddress.getByName("255.255.255.255"));
                // The usual recovery address, in case broadcasts are filtered.
                targets.add(InetAddress.getByName("192.168.1.20"));
                try (DatagramSocket socket = openSocket(address.getAddress())) {
                    found.addAll(Discovery.scan(socket, targets, 1200));
                } catch (IOException ignored) {
                    // this interface cannot be used; try the next one
                }
            }
        }
        return found;
    }

    private void showDevices(List<Discovery.Device> found, String error) {
        long now = System.currentTimeMillis();
        for (Discovery.Device device : found) {
            String ip = device.address.getHostAddress();
            devices.put(ip, device);
            lastSeen.put(ip, now);
        }
        for (String ip : new ArrayList<>(devices.keySet())) {
            if (now - lastSeen.get(ip) > KEEP_MILLIS) {
                devices.remove(ip);
                lastSeen.remove(ip);
            }
        }
        if (error != null) {
            scanStatus.setText("تعذر البحث: " + error);
        } else {
            scanStatus.setText(devices.isEmpty()
                    ? "جاري البحث عن الأجهزة..."
                    : "الأجهزة المكتشفة: " + devices.size());
        }

        StringBuilder key = new StringBuilder();
        for (Map.Entry<String, Discovery.Device> entry : devices.entrySet()) {
            key.append(entry.getKey()).append(entry.getValue().recovery)
                    .append(entry.getValue().description);
        }
        if (key.toString().equals(shownDevices)) {
            return;
        }
        shownDevices = key.toString();
        deviceList.removeAllViews();
        for (Discovery.Device device : devices.values()) {
            deviceList.addView(deviceCard(device));
        }
    }

    private View deviceCard(Discovery.Device device) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(12);
        card.setLayoutParams(params);

        TextView name = new TextView(this);
        name.setText(device.address.getHostAddress());
        name.setTextSize(18);
        name.setTextColor(0xFF1F2733);
        card.addView(name);

        if (!device.description.isEmpty()) {
            TextView details = new TextView(this);
            details.setText(device.description);
            details.setTextColor(0xFF6B7585);
            card.addView(details);
        }

        TextView badge = new TextView(this);
        badge.setText(device.recovery ? "وضع الاستعادة" : "وضع عادي");
        badge.setTextColor(device.recovery ? 0xFF9A5B00 : 0xFF4A5568);
        badge.setBackgroundResource(device.recovery
                ? R.drawable.badge_recovery : R.drawable.badge_normal);
        badge.setPadding(dp(12), dp(4), dp(12), dp(4));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        badgeParams.topMargin = dp(8);
        badge.setLayoutParams(badgeParams);
        card.addView(badge);

        card.setOnClickListener(v -> {
            if (device.recovery) {
                openRecovery(device);
            } else {
                Toast.makeText(this, "أدخل الجهاز في وضع الاستعادة أولاً", Toast.LENGTH_LONG).show();
            }
        });
        return card;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Opens the recovery screen; device is null when the address is typed by hand. */
    private void openRecovery(Discovery.Device device) {
        ipField.setError(null);
        ipField.setText(device != null ? device.address.getHostAddress() : "192.168.1.20");
        ipField.setVisibility(device != null ? View.GONE : View.VISIBLE);
        deviceName.setText(device != null ? device.address.getHostAddress() : "عنوان الجهاز");
        deviceDetails.setText(device != null ? device.description
                : "تأكد أن الجهاز في وضع الاستعادة");
        firmware = null;
        fileInfo.setText("لم يتم اختيار ملف");
        uploadButton.setEnabled(false);
        resultCard.setVisibility(View.GONE);
        titleView.setText("استعادة الجهاز");
        backButton.setVisibility(View.VISIBLE);
        listScreen.setVisibility(View.GONE);
        recoveryScreen.setVisibility(View.VISIBLE);
    }

    private void showList() {
        titleView.setText("الأجهزة");
        backButton.setVisibility(View.GONE);
        recoveryScreen.setVisibility(View.GONE);
        listScreen.setVisibility(View.VISIBLE);
    }

    private void confirmUpload() {
        String ip = deviceIp();
        if (ip == null || firmware == null) {
            return;
        }
        String message = "سيتم رفع " + firmwareName + " إلى " + ip
                + "\nتأكد أن الملف مناسب لطراز جهازك. لا تفصل الكهرباء أثناء العملية.";
        new AlertDialog.Builder(this)
                .setTitle("تأكيد الرفع")
                .setMessage(message)
                .setPositiveButton("ارفع", (dialog, which) -> upload(ip))
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void upload(String ip) {
        byte[] data = firmware;
        // TFTP file names are ASCII; recovery loaders do not care about the exact name.
        String name = firmwareName.replaceAll("[^A-Za-z0-9._-]", "_");
        setBusy(true);
        progressBar.setProgress(0);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        percentView.setText("0%");
        resultView.setText("جاري رفع الملف...");
        resultCard.setVisibility(View.VISIBLE);
        new Thread(() -> {
            String message;
            try {
                InetAddress device = InetAddress.getByName(ip);
                try (DatagramSocket socket = openSocket(device)) {
                    int[] shown = {-1};
                    new TftpClient(socket, device).upload(name, data, (sent, total) -> {
                        int permille = (int) (sent * 1000L / total);
                        if (permille != shown[0]) {
                            shown[0] = permille;
                            runOnUiThread(() -> {
                                progressBar.setProgress(permille);
                                percentView.setText(permille / 10 + "%");
                            });
                        }
                    });
                }
                message = "✔ تم إرسال الملف. الجهاز الآن يتحقق منه ويكتبه.\n"
                        + "لا تفصل الكهرباء لمدة 5 إلى 10 دقائق.\n"
                        + "إن بقي الجهاز على إصداره السابق فقد رفض الملف.";
            } catch (Exception e) {
                message = "✖ فشل الرفع: " + e.getMessage();
            }
            String text = message;
            runOnUiThread(() -> {
                resultView.setText(text);
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                setBusy(false);
            });
        }).start();
    }

    private void setBusy(boolean value) {
        busy = value;
        ipField.setEnabled(!value);
        pickButton.setEnabled(!value);
        backButton.setEnabled(!value);
        uploadButton.setEnabled(!value && firmware != null);
    }
}
