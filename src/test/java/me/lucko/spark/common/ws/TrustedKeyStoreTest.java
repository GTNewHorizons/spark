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

package me.lucko.spark.common.ws;

import me.lucko.spark.common.util.config.FileConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.security.PublicKey;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class TrustedKeyStoreTest {

    @Test
    public void testTrustedKeySurvivesRestart(@TempDir Path tempDir) {
        Path file = tempDir.resolve("config.json");
        PublicKey viewerKey = ViewerSocketConnection.CRYPTO.generateKeyPair().getPublic();

        TrustedKeyStore store = new TrustedKeyStore(new FileConfiguration(file));
        assertFalse(store.trustPendingKey("unknown"));
        store.addPendingKey("client", viewerKey);
        assertFalse(store.isKeyTrusted(viewerKey));
        assertTrue(store.trustPendingKey("client"));
        assertTrue(store.isKeyTrusted(viewerKey));

        TrustedKeyStore restarted = new TrustedKeyStore(new FileConfiguration(file));
        assertTrue(restarted.isKeyTrusted(viewerKey));
    }

    @Test
    public void testStoresSharingAFileKeepEachOthersKeys(@TempDir Path tempDir) {
        Path file = tempDir.resolve("config.json");
        PublicKey clientViewer = ViewerSocketConnection.CRYPTO.generateKeyPair().getPublic();
        PublicKey serverViewer = ViewerSocketConnection.CRYPTO.generateKeyPair().getPublic();

        // the client and the integrated server, both loaded before either trusts a key
        TrustedKeyStore client = new TrustedKeyStore(new FileConfiguration(file));
        TrustedKeyStore server = new TrustedKeyStore(new FileConfiguration(file));

        client.addPendingKey("a", clientViewer);
        assertTrue(client.trustPendingKey("a"));
        server.addPendingKey("b", serverViewer);
        assertTrue(server.trustPendingKey("b"));

        TrustedKeyStore restarted = new TrustedKeyStore(new FileConfiguration(file));
        assertTrue(restarted.isKeyTrusted(clientViewer));
        assertTrue(restarted.isKeyTrusted(serverViewer));
    }
}
