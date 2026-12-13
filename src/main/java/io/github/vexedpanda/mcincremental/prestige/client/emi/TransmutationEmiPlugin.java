package io.github.vexedpanda.mcincremental.prestige.client.emi;

import dev.emi.emi.api.EmiEntrypoint;
import dev.emi.emi.api.EmiPlugin;
import dev.emi.emi.api.EmiRegistry;
import moze_intel.projecte.gameObjs.registries.PEContainerTypes;

/**
 * EMI integration, loaded by EMI only when it is installed (nothing else references this package).
 *
 * <p>Gives ProjectE's transmutation screen (the Transmutation Table, the Transmutation Tablet and the Crafting
 * Transmutation Tablet) a {@link KnowledgeInventoryHandler}, so EMI's recipe tree and craftable checks count learned
 * resources as present while it is open.
 */
@EmiEntrypoint
public final class TransmutationEmiPlugin implements EmiPlugin {
    @Override
    public void register(EmiRegistry registry) {
        registry.addRecipeHandler(PEContainerTypes.TRANSMUTATION_CONTAINER.get(), new KnowledgeInventoryHandler());
    }
}
