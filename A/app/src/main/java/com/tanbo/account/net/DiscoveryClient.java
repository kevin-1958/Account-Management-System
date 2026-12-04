package com.tanbo.account.net;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 局域网服务器发现（UDP）。
 * 向 255.255.255.255:48888 广播文本 TANBO_DISCOVER_V1，
 * 服务器回包 JSON：{"app":"tanbo-account","name":"...","ip":"...","port":19180,"version":"..."}
 * 总超时 1.5 秒，必须在子线程调用。
 */
public final class DiscoveryClient {

    /** UDP 发现端口 */
    public static final int DISCOVER_PORT = 48888;
    /** 发现请求文本 */
    public static final String DISCOVER_REQUEST = "TANBO_DISCOVER_V1";
    /** 总超时（毫秒） */
    public static final long TIMEOUT_MS = 1500L;

    private DiscoveryClient() {
    }

    /** 发现结果 */
    public static class Server {
        public final String name;
        public final String ip;
        public final int port;
        public final String version;

        public Server(String name, String ip, int port, String version) {
            this.name = name == null ? "" : name;
            this.ip = ip == null ? "" : ip;
            this.port = port;
            this.version = version == null ? "" : version;
        }

        /** 形如 192.168.1.50:19180 */
        public String address() {
            return ip + ":" + port;
        }

        /** 形如 DESKTOP-XXX（192.168.1.50:19180） */
        public String display() {
            return (name.isEmpty() ? ip : name) + "（" + address() + "）";
        }
    }

    /**
     * 广播并收集回包，超时返回已收集到的结果。
     * 不允许在主线程调用。
     */
    public static List<Server> discover() throws IOException {
        Map<String, Server> found = new LinkedHashMap<>();
        DatagramSocket socket = new DatagramSocket();
        try {
            socket.setBroadcast(true);
            byte[] request = DISCOVER_REQUEST.getBytes(StandardCharsets.UTF_8);
            InetAddress broadcast = InetAddress.getByName("255.255.255.255");
            socket.send(new DatagramPacket(request, request.length, broadcast, DISCOVER_PORT));

            long deadline = System.currentTimeMillis() + TIMEOUT_MS;
            byte[] buffer = new byte[4096];
            while (true) {
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) {
                    break;
                }
                socket.setSoTimeout((int) Math.max(50L, remain));
                DatagramPacket response = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(response);
                } catch (SocketTimeoutException e) {
                    break;
                }
                String text = new String(response.getData(), 0, response.getLength(),
                        StandardCharsets.UTF_8).trim();
                String fallbackIp = response.getAddress() == null
                        ? "" : response.getAddress().getHostAddress();
                Server server = parse(text, fallbackIp);
                if (server != null) {
                    found.put(server.address(), server);
                }
            }
        } finally {
            socket.close();
        }
        return new ArrayList<>(found.values());
    }

    private static Server parse(String text, String fallbackIp) {
        if (text.isEmpty()) {
            return null;
        }
        try {
            JSONObject o = new JSONObject(text);
            if (!"tanbo-account".equals(o.optString("app", ""))) {
                return null;
            }
            String ip = o.optString("ip", "");
            if (ip.isEmpty()) {
                ip = fallbackIp;
            }
            if (ip.isEmpty()) {
                return null;
            }
            int port = o.optInt("port", ApiClient.DEFAULT_PORT);
            if (port <= 0) {
                port = ApiClient.DEFAULT_PORT;
            }
            return new Server(o.optString("name", ""), ip, port, o.optString("version", ""));
        } catch (JSONException e) {
            return null;
        }
    }
}
