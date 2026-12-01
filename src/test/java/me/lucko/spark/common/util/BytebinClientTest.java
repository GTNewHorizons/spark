/*
 * This file is part of spark.
 *
 *  Copyright (c) lucko (Luck) <luck@lucko.me>
 *  Copyright (c) contributors
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package me.lucko.spark.common.util;

import com.sun.net.httpserver.HttpServer;
import me.lucko.spark.proto.SparkProtos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class BytebinClientTest {

    private static final SparkProtos.HealthData DATA = SparkProtos.HealthData.newBuilder().build();

    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();
    private volatile int status;

    @BeforeEach
    public void startServer() throws IOException {
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        this.server.createContext("/post", exchange -> {
            this.requests.incrementAndGet();
            try (InputStream in = exchange.getRequestBody()) {
                while (in.read() != -1) {
                    // drain
                }
            }
            if (this.status == 201) {
                exchange.getResponseHeaders().add("Location", "abc123");
            }
            exchange.sendResponseHeaders(this.status, -1);
            exchange.close();
        });
        this.server.start();
    }

    @AfterEach
    public void stopServer() {
        this.server.stop(0);
    }

    private BytebinClient client() {
        return new BytebinClient("http://127.0.0.1:" + this.server.getAddress().getPort(), "spark-test");
    }

    @Test
    public void testUpload() throws IOException {
        this.status = 201;
        assertEquals("abc123", client().postContent(DATA, MediaTypes.SPARK_HEALTH_MEDIA_TYPE).key());
    }

    @Test
    public void testErrorStatusIsReported() {
        this.status = 413;
        IOException e = assertThrows(IOException.class, () -> client().postContent(DATA, MediaTypes.SPARK_HEALTH_MEDIA_TYPE));
        assertTrue(e.getMessage().contains("HTTP 413"), e.getMessage());
        assertEquals(1, this.requests.get());
    }
}
