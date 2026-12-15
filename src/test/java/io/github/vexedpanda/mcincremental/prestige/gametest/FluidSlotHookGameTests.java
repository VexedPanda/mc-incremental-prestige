package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.io.IOException;
import java.io.InputStream;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The ModularUI hook the fluid tooltip mixin ({@code client.mixin.FluidSlotTooltipMixin}) injects into is still there in
 * the GregTech build the Pack ships. The mixin is client-only and {@code require = 0}, so nothing else would notice it
 * going away. Read from the class file, not loaded: its tooltip types are client GUI code.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class FluidSlotHookGameTests {
    private static final String FLUID_SLOT = "brachy/modularui/widgets/slot/FluidSlot.class";
    private static final String HOOK = "addAdditionalFluidInfo";
    private static final String HOOK_DESCRIPTOR = "(Lbrachy/modularui/screen/RichTooltip;Lnet/neoforged/neoforge/fluids/FluidStack;)V";

    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void modularUiFluidSlotHasTheTooltipHook(GameTestHelper helper) throws IOException {
        ClassNode node = new ClassNode();
        try (InputStream in = FluidSlotHookGameTests.class.getClassLoader().getResourceAsStream(FLUID_SLOT)) {
            helper.assertTrue(in != null, "ModularUI's FluidSlot should be installed (inside GregTech)");
            new ClassReader(in).accept(node, ClassReader.SKIP_CODE);
        }
        boolean found = node.methods.stream().anyMatch(method -> method.name.equals(HOOK) && method.desc.equals(HOOK_DESCRIPTOR)
                && (method.access & Opcodes.ACC_STATIC) == 0);
        helper.assertTrue(found, "FluidSlot should have " + HOOK + HOOK_DESCRIPTOR);
        helper.succeed();
    }
}
