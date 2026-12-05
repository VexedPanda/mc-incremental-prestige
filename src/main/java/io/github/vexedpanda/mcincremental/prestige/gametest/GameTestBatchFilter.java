package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.lang.reflect.Field;
import java.util.List;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestFunction;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;

/**
 * Dev tooling: with {@code -PgameTestBatches=<regex>} ({@code mcincremental_prestige.gameTestBatches}),
 * {@code runGameTestServer} runs only the batches whose name matches, so one slice of tests can be iterated on without
 * the whole suite. Unset or empty, every test runs. The GameTest server copies its tests before it starts and batches
 * them just after {@link ServerAboutToStartEvent}, so this trims its copy then.
 */
@EventBusSubscriber(modid = McIncrementalPrestige.MODID)
public final class GameTestBatchFilter {
    private GameTestBatchFilter() {}

    @SubscribeEvent
    @SuppressWarnings("unchecked")
    static void onServerAboutToStart(ServerAboutToStartEvent event) {
        String filter = System.getProperty("mcincremental_prestige.gameTestBatches", "");
        if (filter.isBlank() || !(event.getServer() instanceof GameTestServer server)) return;
        try {
            Field field = GameTestServer.class.getDeclaredField("testFunctions");
            field.setAccessible(true);
            List<TestFunction> tests = (List<TestFunction>) field.get(server);
            tests.removeIf(test -> !test.batchName().matches(filter));
            McIncrementalPrestige.LOGGER.info("GameTests: running the {} tests in batches matching {}", tests.size(), filter);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Couldn't filter the GameTests", e);
        }
    }
}
