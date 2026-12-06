package io.github.vexedpanda.mcincremental.prestige.run;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.border.WorldBorder;

/**
 * The world border that confines a Run to its Run area. Server thread only.
 *
 * <p>The border set is always the overworld's, centred on the area's centre times the Run dimension's coordinate
 * scale: vanilla copies the overworld border to the other dimensions (dividing the centre by their scale), saves it
 * and sends it to clients, while a border set on another level directly is neither saved nor synced.
 */
public final class RunBorder {
    private RunBorder() {}

    /** Fits the world border to {@code area}, which lies in {@code level}'s dimension. */
    public static void fit(MinecraftServer server, ServerLevel level, RunArea area) {
        double scale = RunAreas.scale(level);
        WorldBorder border = server.overworld().getWorldBorder();
        border.setCenter(area.middleX() * scale, area.middleZ() * scale);
        border.setSize(area.sizeBlocks());
    }
}
