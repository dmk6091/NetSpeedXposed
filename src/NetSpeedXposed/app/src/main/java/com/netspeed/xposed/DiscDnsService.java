package com.netspeed.xposed;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.os.IBinder;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local DNS filter for root phones. Every name lookup on the phone is sent here first. Names that match an adult
 * list or keyword get "not found"; everything else is passed on to the network's own DNS server.
 */
public class DiscDnsService extends Service {
    static final int PORT = 5354;
    static final String CH = "disc_dns";
    static volatile boolean running;
    private volatile boolean stop;
    private DatagramSocket server;
    private ExecutorService pool;
    private DiscStore st;
    private boolean rulesOn;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (running) return START_STICKY;
        st = new DiscStore(this);
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(new NotificationChannel(CH, "DNS filter", NotificationManager.IMPORTANCE_MIN));
        }
        Notification n = new Notification.Builder(this, CH)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Adult site filter is on")
                .setContentText("Blocking adult names in every app.").setOngoing(true).build();
        try {
            startForeground(77, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } catch (Throwable t) {
            startForeground(77, n);
        }
        running = true;
        stop = false;
        pool = Executors.newFixedThreadPool(8);
        new Thread(this::run, "disc-dns").start();
        return START_STICKY;
    }

    private void status(String s) {
        st.setStr("blk_dns_status", s);
    }

    private void run() {
        try {
            server = new DatagramSocket(PORT);
        } catch (Throwable t) {
            status("Could not open the filter port: " + t.getMessage());
            shutdown();
            return;
        }
        pool.execute(this::acceptLoop);
        // check that forwarding works before sending the phone's lookups here
        if (!selfTest()) {
            status("Filter stopped: it could not reach the network's DNS server, so it was not switched on.");
            shutdown();
            return;
        }
        if (!addRules()) {
            status("Filter stopped: root could not redirect lookups. Is Field Atlas allowed in your root manager?");
            shutdown();
            return;
        }
        status("On. Lookups are filtered.");
    }

    private void acceptLoop() {
        byte[] buf = new byte[1500];
        while (!stop) {
            try {
                final DatagramPacket p = new DatagramPacket(buf, buf.length);
                server.receive(p);
                final byte[] data = Arrays.copyOf(p.getData(), p.getLength());
                final InetAddress from = p.getAddress();
                final int port = p.getPort();
                pool.execute(() -> handle(data, from, port));
            } catch (Throwable t) {
                if (stop) return;
            }
        }
    }

    private void handle(byte[] q, InetAddress from, int port) {
        try {
            byte[] resp;
            String name = name(q);
            if (name != null && name.indexOf('.') > 0 && DiscBlock.matches(this, st, name, name)) {
                resp = nxdomain(q);
                st.setLng("blk_dns_total", st.lng("blk_dns_total", 0) + 1);
                st.setStr("blk_dns_last", name);
            } else {
                resp = forward(q);
            }
            if (resp != null) server.send(new DatagramPacket(resp, resp.length, from, port));
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ packets

    static String name(byte[] b) {
        if (b == null || b.length < 17 || (b[2] & 0x80) != 0 || b[4] != 0 || b[5] == 0) return null;
        StringBuilder sb = new StringBuilder();
        int i = 12;
        while (i < b.length) {
            int l = b[i] & 0xff;
            if (l == 0) break;
            if ((l & 0xC0) != 0) return null;
            i++;
            if (i + l > b.length) return null;
            sb.append(new String(b, i, l, StandardCharsets.US_ASCII)).append('.');
            i += l;
        }
        if (sb.length() == 0) return null;
        sb.setLength(sb.length() - 1);
        return sb.toString().toLowerCase(java.util.Locale.ROOT);
    }

    static byte[] nxdomain(byte[] q) {
        int i = 12;
        while (i < q.length && q[i] != 0) i += (q[i] & 0xff) + 1;
        int end = Math.min(q.length, i + 5);
        byte[] r = Arrays.copyOf(q, end);
        r[2] = (byte) (0x80 | (q[2] & 0x79));
        r[3] = (byte) 0x83;
        for (int k = 6; k < 12; k++) r[k] = 0;
        return r;
    }

    private InetAddress upstream(Network[] outNet) {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            if (n != null) {
                LinkProperties lp = cm.getLinkProperties(n);
                if (lp != null) {
                    List<InetAddress> l = lp.getDnsServers();
                    for (InetAddress a : l) {
                        if (a.getAddress().length == 4) {
                            outNet[0] = n;
                            return a;
                        }
                    }
                    if (!l.isEmpty()) {
                        outNet[0] = n;
                        return l.get(0);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            return InetAddress.getByName("8.8.8.8");
        } catch (Throwable t) {
            return null;
        }
    }

    private byte[] forward(byte[] q) {
        Network[] net = new Network[1];
        InetAddress up = upstream(net);
        if (up == null) return null;
        try (DatagramSocket s = new DatagramSocket()) {
            if (net[0] != null) {
                try {
                    net[0].bindSocket(s);
                } catch (Throwable ignored) {
                }
            }
            s.setSoTimeout(3000);
            s.send(new DatagramPacket(q, q.length, up, 53));
            byte[] buf = new byte[4096];
            DatagramPacket r = new DatagramPacket(buf, buf.length);
            s.receive(r);
            return Arrays.copyOf(buf, r.getLength());
        } catch (Throwable t) {
            return null;
        }
    }

    private boolean selfTest() {
        try (DatagramSocket s = new DatagramSocket()) {
            byte[] q = new byte[]{0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0,
                    7, 'e', 'x', 'a', 'm', 'p', 'l', 'e', 3, 'c', 'o', 'm', 0, 0, 1, 0, 1};
            s.setSoTimeout(5000);
            s.send(new DatagramPacket(q, q.length, InetAddress.getByName("127.0.0.1"), PORT));
            byte[] buf = new byte[1500];
            DatagramPacket r = new DatagramPacket(buf, buf.length);
            s.receive(r);
            return r.getLength() > 12 && buf[0] == 0x12 && buf[1] == 0x34 && (buf[3] & 0x0f) == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------ root rules

    private static String sh(String cmd) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String l;
                while ((l = r.readLine()) != null) sb.append(l).append('\n');
            }
            p.waitFor();
            return sb.toString();
        } catch (Throwable t) {
            return "ERR " + t.getMessage();
        }
    }

    private static String rule(String bin, String op, int uid) {
        return bin + " -w -t nat " + op + " OUTPUT -p udp --dport 53 -m owner ! --uid-owner " + uid
                + " -j REDIRECT --to-ports " + PORT;
    }

    private boolean addRules() {
        int uid = android.os.Process.myUid();
        String cmd = rule("iptables", "-D", uid) + " 2>/dev/null; " + rule("iptables", "-A", uid) + " && echo V4OK; "
                + rule("ip6tables", "-D", uid) + " 2>/dev/null; " + rule("ip6tables", "-A", uid) + " 2>/dev/null;"
                + " nohup sh -c 'while sleep 4; do pidof com.netspeed.xposed >/dev/null || { "
                + rule("iptables", "-D", uid) + "; " + rule("ip6tables", "-D", uid) + "; exit; }; done' >/dev/null 2>&1 &";
        String out = sh(cmd);
        rulesOn = out.contains("V4OK");
        return rulesOn;
    }

    private static void removeRules() {
        int uid = android.os.Process.myUid();
        sh(rule("iptables", "-D", uid) + " 2>/dev/null; " + rule("iptables", "-D", uid) + " 2>/dev/null; "
                + rule("ip6tables", "-D", uid) + " 2>/dev/null; " + rule("ip6tables", "-D", uid) + " 2>/dev/null");
    }

    private void shutdown() {
        stop = true;
        running = false;
        new Thread(() -> {
            removeRules();
            try {
                if (server != null) server.close();
            } catch (Throwable ignored) {
            }
            if (pool != null) pool.shutdownNow();
        }).start();
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (running) {
            stop = true;
            running = false;
            final DatagramSocket s = server;
            final ExecutorService p = pool;
            new Thread(() -> {
                removeRules();
                try {
                    if (s != null) s.close();
                } catch (Throwable ignored) {
                }
                if (p != null) p.shutdownNow();
            }).start();
        }
        super.onDestroy();
    }
}
