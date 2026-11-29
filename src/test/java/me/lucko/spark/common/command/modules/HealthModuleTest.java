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

package me.lucko.spark.common.command.modules;

import me.lucko.bytesocks.client.BytesocksClient;
import me.lucko.spark.common.ws.HealthReportViewerSocket;
import me.lucko.spark.test.plugin.TestSparkPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class HealthModuleTest {

    @Test
    public void closingTheModuleClosesLiveDashboards(@TempDir Path directory) throws Exception {
        try (TestSparkPlugin plugin = new TestSparkPlugin(directory)) {
            FakeSocket fake = new FakeSocket();
            HealthReportViewerSocket socket = new HealthReportViewerSocket(plugin.platform(), new FakeClient(fake));
            HealthModule module = new HealthModule();
            module.track(socket);

            assertTrue(socket.isOpen());
            module.close();

            assertFalse(fake.open);
            assertFalse(socket.isOpen());
        }
    }

    @Test
    public void stopClosesOpenDashboards(@TempDir Path directory) throws Exception {
        try (TestSparkPlugin plugin = new TestSparkPlugin(directory)) {
            HealthModule module = new HealthModule();
            FakeSocket fake = new FakeSocket();
            module.track(new HealthReportViewerSocket(plugin.platform(), new FakeClient(fake)));

            assertEquals(1, module.stopDashboards());
            assertFalse(fake.open);
            assertEquals(0, module.stopDashboards());

            FakeSocket next = new FakeSocket();
            assertTrue(module.track(new HealthReportViewerSocket(plugin.platform(), new FakeClient(next))));
            assertTrue(next.open); // stop isn't shutdown: new dashboards still open
        }
    }

    @Test
    public void dashboardsOpenedDuringShutdownAreClosed(@TempDir Path directory) throws Exception {
        try (TestSparkPlugin plugin = new TestSparkPlugin(directory)) {
            HealthModule module = new HealthModule();
            module.close();

            FakeSocket fake = new FakeSocket();
            HealthReportViewerSocket socket = new HealthReportViewerSocket(plugin.platform(), new FakeClient(fake));

            assertFalse(module.track(socket));
            assertFalse(fake.open);
        }
    }

    private static final class FakeClient implements BytesocksClient {
        private final Socket socket;

        FakeClient(Socket socket) {
            this.socket = socket;
        }

        @Override
        public Socket createAndConnect(Listener listener) {
            return this.socket;
        }

        @Override
        public Socket connect(String channelId, Listener listener) {
            return this.socket;
        }
    }

    private static final class FakeSocket implements BytesocksClient.Socket {
        boolean open = true;

        @Override
        public String channelId() {
            return "test";
        }

        @Override
        public boolean isOpen() {
            return this.open;
        }

        @Override
        public void send(String msg) {
        }

        @Override
        public void close(int statusCode, String reason) {
            this.open = false;
        }

        @Override
        public void closeGracefully(int statusCode, String reason) {
            this.open = false;
        }
    }
}
