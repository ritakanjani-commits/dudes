package com.dudes.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Base64;
import androidx.core.app.NotificationCompat;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

public class DudesNotifyService extends Service {
    public static final String PREFS_NAME = "dudes_prefs";
    public static final String KEY_PHONE = "phone";
    public static final String KEY_MEMBERS = "members";
    public static final String KEY_DEV_ID = "bg_dev_id";

    private static final String CH_BG = "calc_bg";
    private static final String CH_MSG = "dudes_msgs";
    private static final int FG_NOTIF_ID = 1;
    public static final int MSG_NOTIF_ID = 2;

    private static final String MQTT_HOST = "broker.hivemq.com";
    private static final int MQTT_PORT = 8884;
    private static final String GROUP_ID = "8f3a9c2b1e4d9a17";
    private static final String SECRET_KEY_RAW = "DudesPrivateP2PKey_8f3a9c2b1e4d9a17";

    private volatile boolean running = false;
    private Thread workerThread;
    private volatile SSLSocket activeSocket;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification fg = buildForegroundNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(FG_NOTIF_ID, fg, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(FG_NOTIF_ID, fg);
        }

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String phone = prefs.getString(KEY_PHONE, null);
        if (phone == null || phone.isEmpty()) {
            stopSelf();
            return START_NOT_STICKY;
        }

        if (!running) {
            running = true;
            workerThread = new Thread(this::runLoop, "DudesMqttBg");
            workerThread.start();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        closeActiveSocket();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void closeActiveSocket() {
        SSLSocket s = activeSocket;
        activeSocket = null;
        if (s != null) {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    private void runLoop() {
        while (running) {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            String phone = prefs.getString(KEY_PHONE, null);
            if (phone == null || phone.isEmpty()) {
                running = false;
                stopSelf();
                break;
            }
            String devId = prefs.getString(KEY_DEV_ID, null);
            if (devId == null || devId.isEmpty()) {
                devId = Integer.toHexString(new SecureRandom().nextInt());
                prefs.edit().putString(KEY_DEV_ID, devId).apply();
            }

            try {
                connectAndListen(phone, "d_bg_" + phone + "_" + devId);
            } catch (Exception ignored) {
            } finally {
                closeActiveSocket();
            }

            if (running) {
                try { Thread.sleep(5000); } catch (InterruptedException ignored) {}
            }
        }
    }

    private void connectAndListen(String phone, String clientId) throws Exception {
        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket sock = (SSLSocket) factory.createSocket(MQTT_HOST, MQTT_PORT);
        activeSocket = sock;
        sock.setSoTimeout(25000);

        InputStream in = sock.getInputStream();
        OutputStream out = sock.getOutputStream();

        byte[] wsKeyBytes = new byte[16];
        new SecureRandom().nextBytes(wsKeyBytes);
        String wsKey = Base64.encodeToString(wsKeyBytes, Base64.NO_WRAP);

        String req = "GET /mqtt HTTP/1.1\r\n"
                + "Host: " + MQTT_HOST + ":" + MQTT_PORT + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + wsKey + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "Sec-WebSocket-Protocol: mqtt\r\n\r\n";
        out.write(req.getBytes(StandardCharsets.US_ASCII));
        out.flush();

        StringBuilder hdr = new StringBuilder();
        while (true) {
            int b = in.read();
            if (b == -1) throw new EOFException("WS handshake EOF");
            hdr.append((char) b);
            int len = hdr.length();
            if (len >= 4 && hdr.substring(len - 4).equals("\r\n\r\n")) {
                break;
            }
            if (len > 4096) throw new IllegalStateException("Header too long");
        }
        if (!hdr.toString().contains("101")) {
            throw new IllegalStateException("WS upgrade failed");
        }

        sendWsFrame(out, 0x02, buildMqttConnect(clientId, false, 45));

        String msgTopic = "dudes/v1/" + GROUP_ID + "/msg/" + phone;

        while (running) {
            WsFrame frame;
            try {
                frame = readWsFrame(in);
            } catch (SocketTimeoutException timeout) {
                sendWsFrame(out, 0x02, new byte[]{(byte) 0xC0, 0x00});
                continue;
            }
            if (frame == null || frame.opcode == 0x08) {
                break;
            }
            if (frame.opcode == 0x09) {
                sendWsFrame(out, 0x0A, frame.payload);
                continue;
            }
            if (frame.opcode != 0x02 && frame.opcode != 0x00) {
                continue;
            }
            byte[] pkt = frame.payload;
            if (pkt.length < 2) continue;
            int pktType = (pkt[0] & 0xFF) >> 4;
            if (pktType == 2) {
                sendWsFrame(out, 0x02, buildMqttSubscribe(1, msgTopic, 1));
            } else if (pktType == 3) {
                handleMqttPublish(out, pkt);
            }
        }
    }

    private void handleMqttPublish(OutputStream out, byte[] pkt) {
        try {
            int pos = 1;
            int b;
            do {
                if (pos >= pkt.length) return;
                b = pkt[pos++] & 0xFF;
            } while ((b & 0x80) != 0);

            if (pos + 2 > pkt.length) return;
            int topicLen = ((pkt[pos] & 0xFF) << 8) | (pkt[pos + 1] & 0xFF);
            pos += 2;
            if (pos + topicLen > pkt.length) return;
            pos += topicLen;

            int qos = (pkt[0] >> 1) & 0x03;
            if (qos > 0) {
                if (pos + 2 > pkt.length) return;
                int pktIdHi = pkt[pos] & 0xFF;
                int pktIdLo = pkt[pos + 1] & 0xFF;
                pos += 2;
                if (qos == 1) {
                    sendWsFrame(out, 0x02, new byte[]{0x40, 0x02, (byte) pktIdHi, (byte) pktIdLo});
                }
            }

            if (MainActivity.isForeground) {
                return;
            }

            String encPayload = new String(pkt, pos, pkt.length - pos, StandardCharsets.UTF_8);
            String decrypted = decryptAesGcm(encPayload);
            if (decrypted == null) return;

            JSONObject obj = new JSONObject(decrypted);
            String from = obj.optString("from", "");
            if (from.isEmpty()) return;

            showMessageNotification("Calculator", "Calculator notification", MSG_NOTIF_ID);
        } catch (Exception ignored) {
        }
    }

    private String lookupSenderName(String phone) {
        try {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            String membersJson = prefs.getString(KEY_MEMBERS, null);
            if (membersJson != null) {
                JSONObject members = new JSONObject(membersJson);
                if (members.has(phone)) {
                    String name = members.getJSONObject(phone).optString("name", "");
                    if (!name.isEmpty()) return name;
                }
            }
        } catch (Exception ignored) {}
        return phone;
    }

    private String decryptAesGcm(String b64) {
        try {
            byte[] buf = Base64.decode(b64, Base64.DEFAULT);
            if (buf.length <= 12) return null;
            byte[] iv = new byte[12];
            System.arraycopy(buf, 0, iv, 0, 12);
            byte[] ct = new byte[buf.length - 12];
            System.arraycopy(buf, 12, ct, 0, ct.length);

            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] keyBytes = md.digest(SECRET_KEY_RAW.getBytes(StandardCharsets.UTF_8));
            SecretKeySpec keySpec = new SecretKeySpec(keyBytes, "AES");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(128, iv));
            byte[] pt = cipher.doFinal(ct);
            return new String(pt, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private PendingIntent createOpenCalculatorPendingIntent(int requestCode) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        openIntent.putExtra("from_notif", true);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getActivity(this, requestCode, openIntent, flags);
    }

    private void showMessageNotification(String title, String body, int notifId) {
        PendingIntent pi = createOpenCalculatorPendingIntent(0);

        Notification notif = new NotificationCompat.Builder(this, CH_MSG)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();

        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(notifId == FG_NOTIF_ID ? MSG_NOTIF_ID : notifId, notif);
        }
    }

    private Notification buildForegroundNotification() {
        return new NotificationCompat.Builder(this, CH_BG)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle("Calculator")
                .setContentText("Ready")
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setSilent(true)
                .setContentIntent(createOpenCalculatorPendingIntent(1))
                .build();
    }

    private void createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;

            NotificationChannel bg = new NotificationChannel(CH_BG, "Background Sync", NotificationManager.IMPORTANCE_MIN);
            bg.setShowBadge(false);
            bg.setSound(null, null);
            nm.createNotificationChannel(bg);

            NotificationChannel msg = new NotificationChannel(CH_MSG, "Calculator Alerts", NotificationManager.IMPORTANCE_HIGH);
            msg.setShowBadge(false);
            msg.enableVibration(true);
            nm.createNotificationChannel(msg);
        }
    }

    private static class WsFrame {
        final int opcode;
        final byte[] payload;
        WsFrame(int opcode, byte[] payload) {
            this.opcode = opcode;
            this.payload = payload;
        }
    }

    private static void readFully(InputStream in, byte[] buf, int off, int len) throws Exception {
        int read = 0;
        while (read < len) {
            int n = in.read(buf, off + read, len - read);
            if (n == -1) throw new EOFException("WS EOF");
            read += n;
        }
    }

    private static WsFrame readWsFrame(InputStream in) throws Exception {
        int b1 = in.read();
        if (b1 == -1) return null;
        int b2 = in.read();
        if (b2 == -1) return null;

        int opcode = b1 & 0x0F;
        boolean masked = (b2 & 0x80) != 0;
        long len = b2 & 0x7F;
        if (len == 126) {
            byte[] ext = new byte[2];
            readFully(in, ext, 0, 2);
            len = ((ext[0] & 0xFF) << 8) | (ext[1] & 0xFF);
        } else if (len == 127) {
            byte[] ext = new byte[8];
            readFully(in, ext, 0, 8);
            len = 0;
            for (int i = 0; i < 8; i++) len = (len << 8) | (ext[i] & 0xFF);
        }
        byte[] mask = null;
        if (masked) {
            mask = new byte[4];
            readFully(in, mask, 0, 4);
        }
        byte[] payload = new byte[(int) len];
        readFully(in, payload, 0, (int) len);
        if (masked) {
            for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i % 4];
        }
        return new WsFrame(opcode, payload);
    }

    private static synchronized void sendWsFrame(OutputStream out, int opcode, byte[] payload) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        baos.write(0x80 | (opcode & 0x0F));
        int len = payload.length;
        if (len < 126) {
            baos.write(0x80 | len);
        } else if (len < 65536) {
            baos.write(0x80 | 126);
            baos.write((len >> 8) & 0xFF);
            baos.write(len & 0xFF);
        } else {
            baos.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) baos.write((int) ((len >> (8 * i)) & 0xFF));
        }
        byte[] mask = new byte[4];
        new SecureRandom().nextBytes(mask);
        baos.write(mask);
        byte[] masked = new byte[len];
        for (int i = 0; i < len; i++) masked[i] = (byte) (payload[i] ^ mask[i % 4]);
        baos.write(masked);
        out.write(baos.toByteArray());
        out.flush();
    }

    private static void writeMqttString(ByteArrayOutputStream baos, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        baos.write((b.length >> 8) & 0xFF);
        baos.write(b.length & 0xFF);
        baos.write(b, 0, b.length);
    }

    private static void writeRemainingLength(ByteArrayOutputStream baos, int len) {
        do {
            int digit = len % 128;
            len /= 128;
            if (len > 0) digit |= 0x80;
            baos.write(digit);
        } while (len > 0);
    }

    private static byte[] buildMqttConnect(String clientId, boolean cleanSession, int keepAliveSec) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeMqttString(body, "MQTT");
        body.write(4);
        body.write(cleanSession ? 0x02 : 0x00);
        body.write((keepAliveSec >> 8) & 0xFF);
        body.write(keepAliveSec & 0xFF);
        writeMqttString(body, clientId);

        byte[] bodyBytes = body.toByteArray();
        ByteArrayOutputStream pkt = new ByteArrayOutputStream();
        pkt.write(0x10);
        writeRemainingLength(pkt, bodyBytes.length);
        pkt.write(bodyBytes, 0, bodyBytes.length);
        return pkt.toByteArray();
    }

    private static byte[] buildMqttSubscribe(int pktId, String topic, int qos) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write((pktId >> 8) & 0xFF);
        body.write(pktId & 0xFF);
        writeMqttString(body, topic);
        body.write(qos & 0x03);

        byte[] bodyBytes = body.toByteArray();
        ByteArrayOutputStream pkt = new ByteArrayOutputStream();
        pkt.write(0x82);
        writeRemainingLength(pkt, bodyBytes.length);
        pkt.write(bodyBytes, 0, bodyBytes.length);
        return pkt.toByteArray();
    }
}
