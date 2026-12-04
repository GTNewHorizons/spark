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

package me.lucko.spark.forge.plugin;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.Queues;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import me.lucko.spark.common.monitor.ping.PlayerPingProvider;
import me.lucko.spark.common.monitor.tick.TickDetails;
import me.lucko.spark.common.platform.PlatformInfo;
import me.lucko.spark.common.platform.world.ChunkLoadTracker;
import me.lucko.spark.common.platform.world.WorldInfoProvider;
import me.lucko.spark.common.sampler.ThreadDumper;
import me.lucko.spark.common.tick.TickHook;
import me.lucko.spark.common.tick.TickReporter;
import me.lucko.spark.forge.*;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;

import java.util.List;
import java.util.Queue;
import java.util.stream.Stream;

public class Forge1710ServerSparkPlugin extends Forge1710SparkPlugin {
    private final Queue<Runnable> scheduledServerTasks = Queues.newArrayDeque();

    private final ThreadDumper.GameThread gameThreadDumper;
    private Forge1710PlayerPingProvider pingProvider;
    private int ticks;
    // the player list is a plain ArrayList owned by the server thread; spark messages are sent from other threads
    private volatile List<EntityPlayerMP> players;
    private final ChunkLoadTracker chunkLoadTracker = new ChunkLoadTracker(); // GTNH
    private final Forge1710ChunkLoadListener chunkLoadListener = new Forge1710ChunkLoadListener(this.chunkLoadTracker);
    private Forge1710WorldTicks worldTicks; // GTNH

    public static Forge1710ServerSparkPlugin register(Forge1710SparkMod mod, FMLServerStartingEvent event) {
        Forge1710ServerSparkPlugin plugin = new Forge1710ServerSparkPlugin(mod, event.getServer());
        plugin.worldTicks = new Forge1710WorldTicks(event.getServer());
        FMLCommonHandler.instance().bus().register(plugin.worldTicks); // before enable starts the background profiler
        plugin.enable();

        FMLCommonHandler.instance().bus().register(plugin);
        MinecraftForge.EVENT_BUS.register(plugin.chunkLoadListener);
        for (WorldServer world : event.getServer().worldServers) {
            plugin.chunkLoadListener.watchUnloadQueue(world);
        }

        // register commands & permissions
        event.registerServerCommand(plugin.new VanillaCommand());

        return plugin;
    }

    @Override
    public void disable() {
        super.disable();
        FMLCommonHandler.instance().bus().unregister(this);
        FMLCommonHandler.instance().bus().unregister(this.worldTicks);
        MinecraftForge.EVENT_BUS.unregister(this.chunkLoadListener);
    }

    @SubscribeEvent
    public void onServerTickEnd(TickEvent.ServerTickEvent event) {
        if(event.phase == TickEvent.Phase.START) {
            this.players = snapshotPlayers();
            if (this.pingProvider != null && ++this.ticks % 20 == 0) {
                this.pingProvider.update();
            }
            synchronized(scheduledServerTasks) {
                while (!scheduledServerTasks.isEmpty())
                {
                    scheduledServerTasks.poll().run();
                }
            }
        }
    }

    private final MinecraftServer server;

    public Forge1710ServerSparkPlugin(Forge1710SparkMod mod, MinecraftServer server) {
        super(mod);
        this.server = server;
        this.gameThreadDumper = new ThreadDumper.GameThread();
        this.gameThreadDumper.setThread(Thread.currentThread());
        this.players = snapshotPlayers(); // constructed on the server thread
    }

    /** Server thread only. Returns the previous snapshot while nobody joined, left or respawned, to not copy every tick. */
    @SuppressWarnings("unchecked")
    private List<EntityPlayerMP> snapshotPlayers() {
        List<EntityPlayerMP> current = (List<EntityPlayerMP>) this.server.getConfigurationManager().playerEntityList;
        List<EntityPlayerMP> previous = this.players;
        if (previous != null && previous.size() == current.size()) {
            boolean same = true;
            for (int i = 0; i < current.size() && same; i++) {
                same = previous.get(i) == current.get(i); // respawning replaces the player entity
            }
            if (same) {
                return previous;
            }
        }
        return ImmutableList.copyOf(current);
    }

    @Override
    public ThreadDumper getDefaultThreadDumper() {
        return this.gameThreadDumper.get();
    }

    @Override
    public boolean hasPermission(ICommandSender sender, String permission) {
        if (sender instanceof EntityPlayerMP) {
            EntityPlayerMP player = (EntityPlayerMP)sender;
            if(isOp(player))
                return true;
            else {
                String serverOwner = MinecraftServer.getServer().getServerOwner();
                if(player.getGameProfile().getName() != null && serverOwner != null)
                    return serverOwner.equals(player.getGameProfile().getName());
                else
                    return false;
            }
        } else {
            return true;
        }
    }

    @Override
    public Stream<Forge1710CommandSender> getCommandSenders() {
        return Stream.<ICommandSender>concat(
                this.players.stream(),
                Stream.of(this.server)
        ).map(sender -> new Forge1710CommandSender(sender, this));
    }

    @Override
    public TickHook createTickHook() {
        return new Forge1710TickHook(TickEvent.Type.SERVER);
    }

    @Override
    public TickReporter createTickReporter() {
        return new Forge1710TickReporter(TickEvent.Type.SERVER);
    }

    @Override
    public PlayerPingProvider createPlayerPingProvider() {
        this.pingProvider = new Forge1710PlayerPingProvider(this.server); // refreshed every second by onServerTickEnd
        return this.pingProvider;
    }

    @Override
    public ChunkLoadTracker getChunkLoadTracker() {
        return this.chunkLoadTracker;
    }

    @Override
    public TickDetails.Provider getTickDetailsProvider() {
        return new Forge1710TickDetails(this.server, this.chunkLoadTracker, this.worldTicks);

    }

    @Override
    public WorldInfoProvider createWorldInfoProvider() {
        return new Forge1710WorldInfoProvider.Server(FMLCommonHandler.instance().getMinecraftServerInstance());
    }

    @Override
    public void executeSync(Runnable task) {
        synchronized (scheduledServerTasks) {
            scheduledServerTasks.add(task);
        }
    }

    @Override
    public PlatformInfo getPlatformInfo() {
        return new Forge1710PlatformInfo(PlatformInfo.Type.SERVER);
    }

    @Override
    public String getCommandName() {
        return "spark";
    }
}
