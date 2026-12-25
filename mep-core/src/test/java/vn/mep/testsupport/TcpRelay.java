package vn.mep.testsupport;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Cổng TCP cục bộ chuyển tiếp tới một database: mở là database "với tới được", đóng là "tắt" (mọi kết nối đang mở bị cắt), mà không
 * đụng tới PostgreSQL dùng chung của lượt test.
 */
public final class TcpRelay implements AutoCloseable {

    private final ServerSocket server;
    private final String targetHost;
    private final int targetPort;
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private final AtomicInteger accepted = new AtomicInteger();

    private TcpRelay(ServerSocket server, URI target) {
        this.server = server;
        this.targetHost = target.getHost();
        this.targetPort = target.getPort();
    }

    /** Một cổng đang trống, chưa ai nghe. */
    public static int freePort() throws IOException {
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return probe.getLocalPort();
        }
    }

    public static TcpRelay open(int port, String targetJdbcUrl) throws IOException {
        TcpRelay relay =
                new TcpRelay(new ServerSocket(port, 50, InetAddress.getLoopbackAddress()), uriOf(targetJdbcUrl));
        start(relay::acceptAll);
        return relay;
    }

    /** {@code jdbcUrl} nhưng đi qua cổng chuyển tiếp. */
    public static String through(int port, String jdbcUrl) {
        URI target = uriOf(jdbcUrl);
        return jdbcUrl.replace(target.getRawAuthority(), "127.0.0.1:" + port);
    }

    /** Số kết nối đã nhận từ lúc mở. */
    public int accepted() {
        return accepted.get();
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (Socket socket : sockets) {
            socket.close();
        }
    }

    private void acceptAll() {
        try {
            while (true) {
                Socket client = server.accept();
                accepted.incrementAndGet();
                Socket target = new Socket(targetHost, targetPort);
                sockets.add(client);
                sockets.add(target);
                start(() -> pump(client, target));
                start(() -> pump(target, client));
            }
        } catch (IOException closed) {
            // Đóng cổng là cách kết thúc bình thường.
        }
    }

    private static void pump(Socket from, Socket to) {
        try (InputStream in = from.getInputStream();
                OutputStream out = to.getOutputStream()) {
            in.transferTo(out);
        } catch (IOException closed) {
            // Một đầu đã đóng: try-with-resources đóng nốt đầu kia.
        }
    }

    private static void start(Runnable task) {
        Thread.ofPlatform().daemon().name("tcp-relay").start(task);
    }

    private static URI uriOf(String jdbcUrl) {
        return URI.create(jdbcUrl.substring("jdbc:".length()));
    }
}
