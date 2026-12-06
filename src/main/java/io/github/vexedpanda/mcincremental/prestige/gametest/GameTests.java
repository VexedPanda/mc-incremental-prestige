package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.proxy.IEMCProxy;
import net.minecraft.gametest.framework.GameTestHelper;
import javax.annotation.Nullable;

import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Shared GameTest helpers. GameTests only run in dev ({@code runGameTestServer}); these classes are inert in the
 * shipped jar.
 */
public final class GameTests {
    /** A 3x3x3 air structure at {@code data/mcincremental_prestige/structure/empty.nbt}. */
    public static final String EMPTY_TEMPLATE = "empty";

    private GameTests() {}

    /** The reload {@link #rebuildEmcMap} started, so tests that ask while it runs don't start another. */
    @Nullable
    private static CompletableFuture<Void> emcMapReload;

    /**
     * ProjectE builds its EMC map only on player join or {@code /reload}, so on the GameTest server every value is 0
     * until this runs. Call it at the start of any test that reads EMC, then wait with {@code succeedWhen}: the
     * rebuild finishes a few ticks later. Batch order is undefined, so don't rely on another test having done it.
     * The EMC inputs never change during a test run, so the map is built once: a full reload takes over ten seconds,
     * and this does nothing once the map is built or while the first reload is still running.
     */
    public static void rebuildEmcMap(GameTestHelper helper) {
        if (emcMapBuilt() || emcMapReload != null && !emcMapReload.isDone()) return;
        MinecraftServer server = helper.getLevel().getServer();
        emcMapReload = server.reloadResources(server.getPackRepository().getSelectedIds());
    }

    private static boolean emcMapBuilt() {
        return IEMCProxy.INSTANCE.getValue(Items.DIAMOND) == 8192;
    }

    /** For {@code succeedWhen}/{@code thenWaitUntil} after {@link #rebuildEmcMap}: throws until ProjectE has values. */
    public static void assertEmcMapBuilt(GameTestHelper helper) {
        long diamond = IEMCProxy.INSTANCE.getValue(Items.DIAMOND);
        helper.assertTrue(diamond == 8192, "EMC map not rebuilt yet (diamond = " + diamond + ")");
    }

    /**
     * Runs {@code body} with the world's Knowledge (items) set to exactly {@code knowledge}, then puts the Knowledge
     * back as it was, whatever happens. Knowledge is shared by every test and persists in the test world, so a test
     * that depends on what the world knows sets it with this. The superflat test world's own terrain (grass blocks
     * and dirt) is always known too, so it never makes a Candidate area offer an undiscovered block.
     */
    public static void withKnowledge(MinecraftServer server, Collection<ItemStack> knowledge, Runnable body) {
        Set<ItemInfo> before = WorldEmc.knowledge(server);
        List<ItemInfo> wanted = new ArrayList<>(knowledge.stream().map(ItemInfo::fromStack).toList());
        wanted.add(ItemInfo.fromItem(Items.GRASS_BLOCK));
        wanted.add(ItemInfo.fromItem(Items.DIRT));
        setKnowledge(server, before, wanted);
        try {
            body.run();
        } finally {
            setKnowledge(server, WorldEmc.knowledge(server), before);
        }
    }

    /**
     * Sets the world's Knowledge to exactly {@code knowledge} (the test world's terrain not added, unlike {@link
     * #withKnowledge}, so its dirt and grass blocks are undiscovered and every Candidate area offers something new) for
     * a test spanning several ticks. @return what puts the Knowledge back as it was; run it whatever happens
     */
    public static Runnable replaceKnowledge(MinecraftServer server, Collection<ItemStack> knowledge) {
        Set<ItemInfo> before = WorldEmc.knowledge(server);
        setKnowledge(server, before, knowledge.stream().map(ItemInfo::fromStack).toList());
        return () -> setKnowledge(server, WorldEmc.knowledge(server), before);
    }

    private static void setKnowledge(MinecraftServer server, Set<ItemInfo> current, Collection<ItemInfo> wanted) {
        Set<ItemInfo> keep = Set.copyOf(wanted);
        for (ItemInfo info : current) if (!keep.contains(info)) WorldEmc.forget(server, info.createStack());
        for (ItemInfo info : wanted) WorldEmc.learn(server, info);
    }

    /**
     * Builds a player that is not yet in the level: call {@link #join} to add it, which is what a real join does
     * from the level's point of view. It has a real connection object but never negotiated any mod channels, so
     * ProjectE's sync packets to it throw; mod code must tolerate that. It is not in the {@code PlayerList}.
     * {@code makeMockServerPlayerInLevel} can't be used: ProjectE's datapack-sync handler throws for it.
     */
    public static ServerPlayer newPlayer(GameTestHelper helper, String name) {
        return newPlayer(helper, name, null, false);
    }

    /**
     * {@link #joinedPlayer} whose chat and action-bar messages (everything sent through {@code sendSystemMessage},
     * including {@code displayClientMessage}) are added to {@code messages} instead of being sent.
     */
    public static ServerPlayer joinedRecordingPlayer(GameTestHelper helper, String name, List<Component> messages) {
        return join(helper, newPlayer(helper, name, messages, false));
    }

    /**
     * {@link #newPlayer} for the same account as {@code player} (its name and UUID), as a real rejoin makes; its
     * messages are recorded in {@code messages} unless that is null.
     */
    public static ServerPlayer newPlayerLike(GameTestHelper helper, ServerPlayer player, @Nullable List<Component> messages) {
        return newPlayer(helper, new GameProfile(player.getUUID(), player.getScoreboardName()), messages, false);
    }

    /**
     * {@link #joinedPlayer} that can change dimension: mod payloads to it (e.g. ProjectE's knowledge sync on a
     * dimension change) are dropped instead of throwing, since it never negotiated any mod channels.
     */
    public static ServerPlayer joinedTravellingPlayer(GameTestHelper helper, String name) {
        return join(helper, newPlayer(helper, name, null, true));
    }

    /** {@link #joinedRecordingPlayer} that can change dimension, as {@link #joinedTravellingPlayer}. */
    public static ServerPlayer joinedRecordingTravellingPlayer(GameTestHelper helper, String name, List<Component> messages) {
        return join(helper, newPlayer(helper, name, messages, true));
    }

    private static ServerPlayer newPlayer(GameTestHelper helper, String name, List<Component> messages,
            boolean dropModPayloads) {
        return newPlayer(helper, new GameProfile(UUID.randomUUID(), name), messages, dropModPayloads);
    }

    private static ServerPlayer newPlayer(GameTestHelper helper, GameProfile profile, List<Component> messages,
            boolean dropModPayloads) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = messages == null
                ? new ServerPlayer(server, level, profile, cookie.clientInformation())
                : new ServerPlayer(server, level, profile, cookie.clientInformation()) {
                    @Override
                    public void sendSystemMessage(Component message, boolean overlay) {
                        messages.add(message);
                    }
                };
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        player.connection = dropModPayloads
                ? new ServerGamePacketListenerImpl(server, connection, player, cookie) {
                    @Override
                    public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
                        if (!(packet instanceof ClientboundCustomPayloadPacket)) super.send(packet, listener);
                    }
                }
                : new ServerGamePacketListenerImpl(server, connection, player, cookie);
        player.moveTo(helper.absoluteVec(new Vec3(1.5, 1, 1.5)));
        return player;
    }

    /** Adds a player from {@link #newPlayer} to the test's level. Remove it with {@code player.discard()}. */
    public static ServerPlayer join(GameTestHelper helper, ServerPlayer player) {
        helper.getLevel().addNewPlayer(player);
        return player;
    }

    /** {@link #newPlayer} then {@link #join}. */
    public static ServerPlayer joinedPlayer(GameTestHelper helper, String name) {
        return join(helper, newPlayer(helper, name));
    }

    /** Ticks a hopper needs to push 5 items (one per 8 ticks), with room to spare. */
    public static final int HOPPER_TICKS = 80;

    /** Places a hopper above {@code target} (it pushes down into it) holding {@code contents}. */
    public static void placeHopperAbove(GameTestHelper helper, BlockPos target, ItemStack contents) {
        BlockPos pos = target.above();
        helper.setBlock(pos, Blocks.HOPPER);
        helper.assertTrue(helper.getBlockEntity(pos) instanceof HopperBlockEntity, "A hopper should be placed");
        ((HopperBlockEntity) helper.getBlockEntity(pos)).setItem(0, contents);
    }

    /** How many of {@code item} the hopper at {@code pos} holds. */
    public static int hopperCount(GameTestHelper helper, BlockPos pos, Item item) {
        HopperBlockEntity hopper = (HopperBlockEntity) helper.getBlockEntity(pos);
        int count = 0;
        for (int slot = 0; slot < hopper.getContainerSize(); slot++) {
            if (hopper.getItem(slot).is(item)) count += hopper.getItem(slot).getCount();
        }
        return count;
    }
}
