package com.aether.pets.pet;

import com.aether.config.paper.MessageBundle;
import com.aether.hook.skin.SkinSource;
import com.aether.item.GuiItemSpec;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.api.action.ActionCategory;
import com.aether.pets.api.action.ActionContext;
import com.aether.pets.api.action.ActionResult;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.action.StopReason;
import com.aether.pets.api.appearance.AppearanceRegistry;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Manages ephemeral live preview pets and sequential action showcases without touching
 * persisted {@link UserPetData}.
 */
final class PetPreviewController {

    private final AetherPetsRuntime runtime;
    private final PetManagerImpl manager;

    PetPreviewController(AetherPetsRuntime runtime, PetManagerImpl manager) {
        this.runtime = runtime;
        this.manager = manager;
    }

    CompletableFuture<Boolean> spawnPreviewPet(
        Player owner,
        EntityType entityType,
        boolean baby,
        @Nullable String actionOrAll
    ) {
        if (owner == null || entityType == null || !runtime.schemaRegistry().isEntitySupported(entityType)) {
            return CompletableFuture.completedFuture(false);
        }
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        Runnable task = () -> {
            try {
                if (!owner.isOnline() || owner.isDead()) {
                    future.complete(false);
                    return;
                }
                manager.despawnPetOnCurrentThread(owner.getUniqueId());

                String shortName = entityType.getName().getKey();
                boolean effectiveBaby = baby && EntityCapabilities.supportsBaby(entityType);
                double previewScale = previewScaleFor(entityType);
                AppearanceRegistry.AppearanceSpec spec = new AppearanceRegistry.AppearanceSpec(
                    "auto",
                    entityType.getName().toString(),
                    previewScale,
                    true,
                    false,
                    effectiveBaby,
                    true,
                    true,
                    true,
                    entityType.equals(EntityTypes.PLAYER) ? SkinSource.MIRROR : null,
                    entityType.equals(EntityTypes.ITEM_DISPLAY) ? GuiItemSpec.simple("AMETHYST_CLUSTER") : null,
                    Map.of(),
                    Map.of()
                );

                String tagTpl = runtime.messageService().raw(owner.locale(), effectiveBaby ? "preview.nametag-baby" : "preview.nametag");
                String tagName = tagTpl.isEmpty()
                    ? (effectiveBaby ? "<aqua>[Preview] baby " + shortName + "</aqua>" : "<aqua>[Preview] " + shortName + "</aqua>")
                    : tagTpl.replace("<entity>", shortName);
                PetDefinition previewDef = new PetDefinition(
                    "preview:" + shortName + (effectiveBaby ? ":baby" : ""),
                    tagName,
                    "",
                    spec,
                    previewScale,
                    0.0,
                    runtime.pluginConfig().movement().shoulderOffset(),
                    true,
                    runtime.pluginConfig().interaction().defaultHitboxWidth(),
                    runtime.pluginConfig().interaction().defaultHitboxHeight(),
                    GuiItemSpec.simple("AMETHYST_CLUSTER"),
                    List.of(),
                    null,
                    null, null, null, null, null, null, null
                );

                PetAppearance appearance = runtime.appearanceRegistryImpl().resolve(spec);
                UserPetData tempData = new UserPetData(owner.getUniqueId(), owner.getName(), previewDef.id(), true, null, false, false);
                ActivePetImpl pet = new ActivePetImpl(runtime, owner, previewDef, appearance, tempData);
                manager.putActivePet(owner.getUniqueId(), pet);
                pet.start(owner);

                String targetAction = (actionOrAll == null || actionOrAll.isBlank()) ? "special" : actionOrAll;
                if (targetAction.equalsIgnoreCase("all")) {
                    List<String> sequence = buildShowcaseSequence(entityType);
                    pet.playAction(new ShowcaseAction(runtime, owner.getUniqueId(), sequence));
                } else {
                    runtime.actionRegistry().createForEntity(targetAction, entityType).ifPresent(pet::playAction);
                }
                future.complete(true);
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        };

        runtime.scheduler().runHereOrForEntity(owner, task, () -> future.complete(false));
        return future;
    }

    private List<String> buildShowcaseSequence(EntityType entityType) {
        ActionRegistryImpl registry = (ActionRegistryImpl) runtime.actionRegistry();
        ActionRegistryImpl.EntityActionProfile profile = registry.describeForEntity(entityType);
        LinkedHashSet<String> seq = new LinkedHashSet<>();
        for (var meta : profile.exclusiveActions()) {
            seq.add(meta.id());
        }
        seq.add(profile.specialActionId());
        seq.add("wave_hello");
        seq.add("sit");
        seq.add("idle_nap");
        seq.add("petted");
        seq.add("celebrate");
        seq.add("react_rest");
        seq.add("react_alarm");
        seq.add("react_strike");
        return List.copyOf(seq);
    }

    private static double previewScaleFor(EntityType type) {
        if (type.equals(EntityTypes.ENDER_DRAGON) || type.equals(EntityTypes.GIANT)) return 0.14;
        if (type.equals(EntityTypes.GHAST) || type.equals(EntityTypes.HAPPY_GHAST)) return 0.25;
        if (type.equals(EntityTypes.WITHER)) return 0.32;
        if (type.equals(EntityTypes.WARDEN) || type.equals(EntityTypes.RAVAGER)
            || type.equals(EntityTypes.IRON_GOLEM) || type.equals(EntityTypes.CREAKING)
            || type.equals(EntityTypes.ELDER_GUARDIAN)) return 0.42;
        if (type.equals(EntityTypes.CAMEL) || type.equals(EntityTypes.CAMEL_HUSK)
            || type.equals(EntityTypes.SNIFFER)) return 0.55;
        return 0.85;
    }

    private static final class ShowcaseAction implements PetAction {

        private static final int STEP_TICKS = 45;
        private final AetherPetsRuntime runtime;
        private final UUID ownerUuid;
        private final List<String> actionIds;
        private int stepIndex = -1;
        private int stepTick = 0;
        private @Nullable PetAction currentSub;

        private ShowcaseAction(AetherPetsRuntime runtime, UUID ownerUuid, List<String> actionIds) {
            this.runtime = runtime;
            this.ownerUuid = ownerUuid;
            this.actionIds = actionIds;
        }

        @Override
        public String id() {
            return "showcase";
        }

        @Override
        public ActionCategory category() {
            return ActionCategory.EMOTE;
        }

        @Override
        public boolean suppressesBobbing() {
            return currentSub != null && currentSub.suppressesBobbing();
        }

        @Override
        public void onStart(ActionContext ctx) {
            advanceStep(ctx);
        }

        @Override
        public ActionResult tick(ActionContext ctx, int elapsedTicks) {
            if (currentSub == null) {
                return ActionResult.FINISHED;
            }
            ActionResult res = currentSub.tick(ctx, stepTick++);
            if (res == ActionResult.FINISHED || stepTick >= STEP_TICKS) {
                finishCurrentSub(ctx, StopReason.COMPLETED);
                if (!advanceStep(ctx)) {
                    return ActionResult.FINISHED;
                }
            }
            return ActionResult.RUNNING;
        }

        @Override
        public void onStop(ActionContext ctx, StopReason reason) {
            finishCurrentSub(ctx, reason);
        }

        private boolean advanceStep(ActionContext ctx) {
            ActionRegistryImpl registry = (ActionRegistryImpl) runtime.actionRegistry();
            EntityType entityType = ctx.pet().appearance().entityType();
            while (stepIndex + 1 < actionIds.size()) {
                stepIndex++;
                String nextId = actionIds.get(stepIndex);
                PetAction next = registry.createForEntityOrNull(nextId, entityType);
                if (next != null) {
                    currentSub = next;
                    stepTick = 0;
                    next.onStart(ctx);
                    int displayNum = stepIndex + 1;
                    int total = actionIds.size();
                    Player owner = Bukkit.getPlayer(ownerUuid);
                    if (owner != null) {
                        runtime.scheduler().runForEntity(owner, () -> {
                            if (!owner.isOnline()) return;
                            owner.sendActionBar(runtime.messageService().render(
                                owner.locale(),
                                "preview.showcase-actionbar",
                                MessageBundle.unparsed("current", String.valueOf(displayNum)),
                                MessageBundle.unparsed("total", String.valueOf(total)),
                                MessageBundle.unparsed("action", nextId)
                            ));
                        }, null);
                    }
                    return true;
                }
            }
            return false;
        }

        private void finishCurrentSub(ActionContext ctx, StopReason reason) {
            if (currentSub != null) {
                currentSub.onStop(ctx, reason);
                ctx.clearTraitOverlays();
                ctx.clearEquipmentOverlays();
                ctx.restoreDefaultTargetProvider();
                currentSub = null;
            }
        }
    }
}
