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

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.relauncher.ReflectionHelper;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import me.lucko.spark.common.platform.world.AbstractChunkInfo;
import me.lucko.spark.common.platform.world.CountMap;
import me.lucko.spark.common.platform.world.ForcedChunks;
import me.lucko.spark.common.platform.world.TileEntityCounts;
import me.lucko.spark.common.platform.world.WorldInfoProvider;
import me.lucko.spark.common.platform.world.WorldObjects;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.GameRules;
import net.minecraft.world.WorldServer;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraftforge.common.ForgeChunkManager;

import java.util.*;
import java.util.stream.Collectors;

public abstract class Forge1710WorldInfoProvider implements WorldInfoProvider {
    protected void encodeGameRules(GameRulesResult result, GameRules rules, String worldName) {
        for (String rule : rules.getRules()) {
            if (rule == null) {
                continue;
            }
            String value = rules.getGameRuleStringValue(rule);
            if (value != null) {
                result.put(rule, worldName, value);
            }
        }

    }

    protected void setDefaultGameRules(GameRulesResult result) {
        GameRules vanillaRules = new GameRules();

        result.getRules().entrySet().stream().filter(entry -> entry.getValue().getDefaultValue() == null).map(Map.Entry::getKey).collect(Collectors.toList()).forEach(rule -> {
            String def = vanillaRules.getGameRuleStringValue(rule);
            result.putDefault(rule, def != null ? def : "");
        });
    }

    public static final class Server extends Forge1710WorldInfoProvider {
        private final MinecraftServer server;

        public Server(MinecraftServer server) {
            this.server = server;
        }

        @Override
        public ChunksResult<ForgeChunkInfo> pollChunks() {
            ChunksResult<ForgeChunkInfo> data = new ChunksResult<>();

            TileEntityTypes tileEntityTypes = new TileEntityTypes();
            ForcedChunks forced = new ForcedChunks();
            for (WorldServer level : this.server.worldServers) {
                ArrayList<ForgeChunkInfo> list = new ArrayList<>();
                for(Chunk chunk : (List<Chunk>)level.theChunkProviderServer.loadedChunks) {
                    list.add(new ForgeChunkInfo(chunk, tileEntityTypes));
                }
                data.put(level.provider.getDimensionName(), list);
                addForcedChunks(forced, level);
            }
            data.setForcedChunks(forced);

            return data;
        }

        // GTNH
        private static void addForcedChunks(ForcedChunks forced, WorldServer level) {
            String world = level.provider.getDimensionName();
            int dimension = level.provider.dimensionId;
            for (Map.Entry<ChunkCoordIntPair, ForgeChunkManager.Ticket> entry : ForgeChunkManager.getPersistentChunksFor(level).entries()) {
                ForgeChunkManager.Ticket ticket = entry.getValue();
                boolean onEntity = ticket.getType() == ForgeChunkManager.Type.ENTITY;
                forced.add(world, dimension, entry.getKey().chunkXPos, entry.getKey().chunkZPos, ticket, ticket.getModId(), ticket.isPlayerTicket(), onEntity);
            }
        }

        @Override
        public CountsResult pollCounts() {
            int players = this.server.getCurrentPlayerCount();
            int entities = 0;
            int tileEntities = 0;
            int chunks = 0;

            for (WorldServer level : this.server.worldServers) {
                entities += level.loadedEntityList.size();
                tileEntities += level.loadedTileEntityList.size();
                chunks += level.getChunkProvider().getLoadedChunkCount();
            }

            return new CountsResult(players, entities, tileEntities, chunks);
        }

        // GTNH
        @Override
        public WorldObjects pollWorldObjects() {
            if (!this.server.isDedicatedServer()) {
                return null; // the client's copies share these classes, so the histogram would show them as kept alive
            }
            WorldObjects objects = new WorldObjects();
            knownClasses(objects);
            objects.knownWorld(WorldServer.class);
            for (WorldServer level : this.server.worldServers) {
                countWorld(objects, level, (List<Chunk>) level.theChunkProviderServer.loadedChunks);
            }
            return objects;
        }

        @Override
        public GameRulesResult pollGameRules() {
            GameRulesResult data = new GameRulesResult();

            for (WorldServer world : server.worldServers) {
                encodeGameRules(data, world.getGameRules(), world.provider.getDimensionName());
            }

            setDefaultGameRules(data);

            return data;
        }
    }

    @SideOnly(Side.CLIENT)
    public static final class Client extends Forge1710WorldInfoProvider {
        private final Minecraft client;

        public Client(Minecraft client) {
            this.client = client;
        }

        @Override
        public ChunksResult<ForgeChunkInfo> pollChunks() {
            ChunksResult<ForgeChunkInfo> data = new ChunksResult<>();

            WorldClient level = this.client.theWorld;
            if (level == null) {
                return null;
            }

            ArrayList<ForgeChunkInfo> list = new ArrayList<>();
            IChunkProvider provider = level.getChunkProvider();
            if(provider instanceof ChunkProviderClient) {
                List<Chunk> chunks = ReflectionHelper.getPrivateValue(ChunkProviderClient.class, (ChunkProviderClient)provider, "chunkListing", "field_73237_c");
                TileEntityTypes tileEntityTypes = new TileEntityTypes();
                for(Chunk chunk : chunks) {
                    list.add(new ForgeChunkInfo(chunk, tileEntityTypes));
                }
            }

            data.put(level.provider.getDimensionName(), list);

            return data;
        }

        @Override
        public CountsResult pollCounts() {
            WorldClient level = this.client.theWorld;
            if (level == null) {
                return null;
            }

            return new CountsResult(-1, level.loadedEntityList.size(), level.loadedTileEntityList.size(), level.getChunkProvider().getLoadedChunkCount());
        }

        // GTNH: only on a remote server: in single player the heap also holds the integrated server's worlds, which
        // can't be counted from the client thread
        @Override
        public WorldObjects pollWorldObjects() {
            WorldClient level = this.client.theWorld;
            if (level == null || this.client.isIntegratedServerRunning() || !(level.getChunkProvider() instanceof ChunkProviderClient)) {
                return null;
            }
            WorldObjects objects = new WorldObjects();
            knownClasses(objects);
            objects.knownWorld(WorldClient.class);
            List<Chunk> chunks = ReflectionHelper.getPrivateValue(ChunkProviderClient.class, (ChunkProviderClient) level.getChunkProvider(), "chunkListing", "field_73237_c");
            countWorld(objects, level, chunks);
            return objects;
        }

        @Override
        public GameRulesResult pollGameRules() {
            WorldClient world = this.client.theWorld;
            if (world == null) {
                return null;
            }

            GameRulesResult data = new GameRulesResult();

            encodeGameRules(data, world.getGameRules(), world.provider.getDimensionName());

            setDefaultGameRules(data);

            return data;
        }
    }

    // GTNH: the registered tile entity and entity classes, so those the worlds hold none of still get a count of 0
    @SuppressWarnings("unchecked")
    static void knownClasses(WorldObjects objects) {
        Map<Class<?>, String> tileEntities = ReflectionHelper.getPrivateValue(TileEntity.class, null, "classToNameMap", "field_145853_j");
        for (Class<?> type : tileEntities.keySet()) {
            objects.knownTileEntity(type);
        }
        for (Object type : EntityList.classToStringMapping.keySet()) {
            objects.knownEntity((Class<?>) type);
        }
        objects.knownChunk(Chunk.class);
    }

    static void countWorld(WorldObjects objects, World level, List<Chunk> chunks) {
        objects.addWorld(level.getClass());
        for (Chunk chunk : chunks) {
            objects.addChunk(chunk.getClass());
            for (TileEntity tileEntity : chunk.chunkTileEntityMap.values()) {
                objects.addTileEntity(tileEntity.getClass());
            }
        }
        for (Object entity : level.loadedEntityList) {
            objects.addEntity(entity.getClass());
        }
    }

    static final class ForgeChunkInfo extends AbstractChunkInfo<Class<? extends Entity>> {
        private final CountMap<Class<? extends Entity>> entityCounts;
        private final TileEntityCounts tileEntityCounts;

        ForgeChunkInfo(Chunk chunk, TileEntityTypes tileEntityTypes) {
            super(chunk.xPosition, chunk.zPosition);

            this.entityCounts = new CountMap.Simple<>(new HashMap<>());
            for(List<Entity> entityList : chunk.entityLists) {
                entityList.forEach(entity -> {
                    this.entityCounts.increment(entity.getClass());
                });
            }

            // GTNH: ticking = what World.addTileEntity puts in loadedTileEntityList
            this.tileEntityCounts = new TileEntityCounts();
            for (TileEntity tileEntity : chunk.chunkTileEntityMap.values()) {
                this.tileEntityCounts.add(tileEntityTypes.name(tileEntity), tileEntity.canUpdate());
            }
        }

        @Override
        public CountMap<Class<? extends Entity>> getEntityCounts() {
            return this.entityCounts;
        }

        @Override
        public TileEntityCounts getTileEntityCounts() {
            return this.tileEntityCounts;
        }

        @Override
        public String entityTypeName(Class<? extends Entity> type) {
            return (String)EntityList.classToStringMapping.get(type);
        }
    }

    /**
     * GTNH: tile entity type names for {@link TileEntityCounts}: the class name, or the machine for GregTech's.
     */
    static final class TileEntityTypes {
        private static volatile boolean gregtech = Loader.isModLoaded("gregtech");
        private final Map<Integer, String> gregtechNames = new HashMap<>(); // meta tile id -> name

        String name(TileEntity tileEntity) {
            if (gregtech) {
                try {
                    String name = Forge1710GregTechTypes.name(tileEntity, this.gregtechNames);
                    if (name != null) {
                        return name;
                    }
                } catch (RuntimeException e) {
                    // a broken machine: count it under its class
                } catch (LinkageError e) {
                    gregtech = false; // a GregTech whose API moved: name its machines by class from now on
                }
            }
            return tileEntity.getClass().getName();
        }
    }


}
