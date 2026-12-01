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

package me.lucko.spark.forge;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.Mod.EventHandler;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.event.FMLServerStoppingEvent;
import cpw.mods.fml.relauncher.Side;
import me.lucko.spark.forge.plugin.Forge1710ClientSparkPlugin;
import me.lucko.spark.forge.plugin.Forge1710ServerSparkPlugin;
import net.bytebuddy.agent.ByteBuddyAgent;
import net.minecraft.launchwrapper.Launch;

import java.nio.file.Path;

// modid and name must match modId and modName in gradle.properties, which fill in mcmod.info
@Mod(
        modid = "sparkNH",
        name = "sparkNH",
        version = Tags.VERSION,
        acceptableRemoteVersions = "*"
)
public class Forge1710SparkMod {

    private Path configDirectory;
    private Forge1710ServerSparkPlugin activeServerPlugin;

    public String getVersion() {
        String version = Forge1710SparkMod.class.getAnnotation(Mod.class).version();
        // git tags are "v1.2.3"; callers add their own "v"
        return version.startsWith("v") ? version.substring(1) : version;
    }

    @EventHandler
    public void preInit(FMLPreInitializationEvent e) {
        excludeAgentFromTransformers(e);
        Path configDir = e.getModConfigurationDirectory().toPath();
        Path sparkDir = configDir.resolve("spark");
        boolean client = FMLCommonHandler.instance().getSide() == Side.CLIENT;
        for (String change : Forge1710LegacyFiles.migrate(configDir, sparkDir, client, e.getModLog()::warn)) {
            e.getModLog().info(change);
        }
        if (Forge1710LegacyFiles.hasUnmovedConfig(configDir, sparkDir)) {
            // keep the old settings (e.g. a private upload server) rather than starting on defaults
            e.getModLog().warn("Could not move config/config.json to config/spark/, using config/ for spark's files until it can");
            this.configDirectory = configDir;
        } else {
            this.configDirectory = sparkDir;
        }
    }

    @EventHandler
    public void clientInit(FMLInitializationEvent e) {
        if (FMLCommonHandler.instance().getSide() == Side.CLIENT) {
            Forge1710ClientSparkPlugin.register(this);
        }
    }

    @EventHandler
    public void serverInit(FMLServerStartingEvent e) {
        this.activeServerPlugin = Forge1710ServerSparkPlugin.register(this, e);
    }

    @EventHandler
    public void serverStop(FMLServerStoppingEvent e) {
        if (this.activeServerPlugin != null) {
            this.activeServerPlugin.disable();
            this.activeServerPlugin = null;
        }
    }

    /**
     * On Java 9+ ByteBuddy attaches spark's agent from a separate JVM running its Attacher class, which calls
     * System.exit. ByteBuddy loads that class in the game to hand it to that JVM, and FML's TerminalTransformer
     * then logs a "MOD HAS DIRECT REFERENCE System.exit()" warning, although it never runs in the game.
     * ByteBuddy's classes need no transforming.
     */
    private static void excludeAgentFromTransformers(FMLPreInitializationEvent e) {
        try {
            String name = ByteBuddyAgent.class.getName(); // relocated in the shipped jar
            Launch.classLoader.addTransformerExclusion(name.substring(0, name.lastIndexOf('.') + 1));
        } catch (Throwable t) {
            e.getModLog().debug("Could not exclude ByteBuddy from class transformers", t);
        }
    }

    public Path getConfigDirectory() {
        if (this.configDirectory == null) {
            throw new IllegalStateException("Config directory not set");
        }
        return this.configDirectory;
    }
}
