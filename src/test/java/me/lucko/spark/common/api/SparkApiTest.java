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

package me.lucko.spark.common.api;

import me.lucko.spark.api.SparkProvider;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class SparkApiTest {

    @Test
    public void testIntegratedServerStopKeepsClientApi() {
        SparkApi client = new SparkApi(null);
        SparkApi server = new SparkApi(null);

        SparkApi.register(client);
        SparkApi.register(server);
        assertSame(server, SparkProvider.get());

        SparkApi.unregister(server);
        assertSame(client, SparkProvider.get());

        SparkApi.unregister(client);
        assertThrows(IllegalStateException.class, SparkProvider::get);
    }
}
