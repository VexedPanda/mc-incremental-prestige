package io.github.vexedpanda.mcincremental.prestige.client.emi;

import dev.emi.emi.api.EmiEntrypoint;
import dev.emi.emi.api.EmiPlugin;
import dev.emi.emi.api.EmiRegistry;
import moze_intel.projecte.gameObjs.registries.PEContainerTypes;

/**
 * EMI integration, loaded by EMI only when it is installed (nothing else references this package).
 *
 * <p>Gives ProjectE's transmutation screen (the Transmutation Table and the Transmutation Tablet, including ProjectE
 * Transmutation Table Overhaul's replacement screen for them) a {@link KnowledgeInventoryHandler}, so EMI's recipe tree
 * and craftable checks count learned resources as present while it is open. The Overhaul's Transmutation Crafting Table
 * has its own menu type, which ProjectE Addon (TTO Tweaks) gives its own EMI handler (counting learned items and filling
 * the grid), so it is left alone here: EMI uses the first handler registered for a menu.
 */
@EmiEntrypoint
public final class TransmutationEmiPlugin implements EmiPlugin {
    @Override
    public void register(EmiRegistry registry) {
        registry.addRecipeHandler(PEContainerTypes.TRANSMUTATION_CONTAINER.get(), new KnowledgeInventoryHandler());
    }
}
