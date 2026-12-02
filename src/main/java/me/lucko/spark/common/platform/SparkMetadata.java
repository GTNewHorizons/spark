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

package me.lucko.spark.common.platform;

import me.lucko.spark.common.SparkPlatform;
import me.lucko.spark.common.command.sender.CommandSender;
import me.lucko.spark.common.monitor.memory.GarbageCollectorStatistics;
import me.lucko.spark.common.sampler.source.SourceMetadata;
import me.lucko.spark.proto.SparkHeapProtos.HeapMetadata;
import me.lucko.spark.proto.SparkProtos;
import me.lucko.spark.proto.SparkProtos.HealthMetadata;
import me.lucko.spark.proto.SparkProtos.PlatformMetadata;
import me.lucko.spark.proto.SparkProtos.PlatformStatistics;
import me.lucko.spark.proto.SparkProtos.SystemStatistics;
import me.lucko.spark.proto.SparkSamplerProtos.SamplerMetadata;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;

public class SparkMetadata {

    private static final int DATA_VERSION = 2;
    /** sparkNH's own data version, see PlatformMetadata.sparknh_data_version in spark.proto (raise it there too) */
    public static final int SPARKNH_DATA_VERSION = 2;

    public static SparkMetadata gather(SparkPlatform platform, CommandSender.Data creator, Map<String, GarbageCollectorStatistics> initialGcStats) {
        PlatformMetadata platformMetadata = platform.getPlugin().getPlatformInfo().toData(platform.getPlugin().getVersion(), DATA_VERSION).toProto()
                .toBuilder()
                .setSparknhDataVersion(SPARKNH_DATA_VERSION)
                .build();

        PlatformStatistics platformStatistics = null;
        try {
            platformStatistics = platform.getStatisticsProvider().getPlatformStatistics(initialGcStats, true);
        } catch (Exception e) {
            platform.getPlugin().log(Level.WARNING, "Failed to gather platform statistics", e);
        }

        SystemStatistics systemStatistics = null;
        try {
            systemStatistics = platform.getStatisticsProvider().getSystemStatistics();
        } catch (Exception e) {
            platform.getPlugin().log(Level.WARNING, "Failed to gather system statistics", e);
        }

        long generatedTime = System.currentTimeMillis();

        Collection<SourceMetadata> sources = platform.getPlugin().getKnownSources();

        SparkProtos.Metrics metrics = platform.getMetrics().exportProto();

        return new SparkMetadata(creator, platformMetadata, platformStatistics, systemStatistics, generatedTime, sources, metrics);
    }

    private final CommandSender.Data creator;
    private final PlatformMetadata platformMetadata;
    private final PlatformStatistics platformStatistics;
    private final SystemStatistics systemStatistics;
    private final long generatedTime;
    private final Collection<SourceMetadata> sources;
    private final SparkProtos.Metrics metrics;

    public SparkMetadata(CommandSender.Data creator, PlatformMetadata platformMetadata, PlatformStatistics platformStatistics, SystemStatistics systemStatistics, long generatedTime, Collection<SourceMetadata> sources, SparkProtos.Metrics metrics) {
        this.creator = creator;
        this.platformMetadata = platformMetadata;
        this.platformStatistics = platformStatistics;
        this.systemStatistics = systemStatistics;
        this.generatedTime = generatedTime;
        this.sources = sources;
        this.metrics = metrics;
    }

    @SuppressWarnings("DuplicatedCode")
    public void writeTo(HealthMetadata.Builder builder) {
        if (this.creator != null) builder.setCreator(this.creator.toProto());
        if (this.platformMetadata != null) builder.setPlatformMetadata(this.platformMetadata);
        if (this.platformStatistics != null) builder.setPlatformStatistics(this.platformStatistics);
        if (this.systemStatistics != null) builder.setSystemStatistics(this.systemStatistics);
        builder.setGeneratedTime(this.generatedTime);
        if (this.sources != null) {
            for (SourceMetadata source : this.sources) {
                builder.putSources(source.getName().toLowerCase(Locale.ROOT), source.toProto());
            }
        }
        if (this.metrics != null) builder.setMetrics(this.metrics);
    }

    @SuppressWarnings("DuplicatedCode")
    public void writeTo(SamplerMetadata.Builder builder) {
        if (this.creator != null) builder.setCreator(this.creator.toProto());
        if (this.platformMetadata != null) builder.setPlatformMetadata(this.platformMetadata);
        if (this.platformStatistics != null) builder.setPlatformStatistics(this.platformStatistics);
        if (this.systemStatistics != null) builder.setSystemStatistics(this.systemStatistics);
        builder.setEndTime(this.generatedTime);
        if (this.sources != null) {
            for (SourceMetadata source : this.sources) {
                builder.putSources(source.getName().toLowerCase(Locale.ROOT), source.toProto());
            }
        }
        if (this.metrics != null) builder.setMetrics(this.metrics);
    }

    @SuppressWarnings("DuplicatedCode")
    public void writeTo(HeapMetadata.Builder builder) {
        if (this.creator != null) builder.setCreator(this.creator.toProto());
        if (this.platformMetadata != null) builder.setPlatformMetadata(this.platformMetadata);
        if (this.platformStatistics != null) builder.setPlatformStatistics(this.platformStatistics);
        if (this.systemStatistics != null) builder.setSystemStatistics(this.systemStatistics);
        builder.setGeneratedTime(this.generatedTime);
        if (this.sources != null) {
            for (SourceMetadata source : this.sources) {
                builder.putSources(source.getName().toLowerCase(Locale.ROOT), source.toProto());
            }
        }
        if (this.metrics != null) builder.setMetrics(this.metrics);
    }

}
