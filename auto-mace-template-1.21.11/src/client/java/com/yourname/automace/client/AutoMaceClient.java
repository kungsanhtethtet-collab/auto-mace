package com.yourname.automace.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

public class AutoMaceClient implements ClientModInitializer {
    private static KeyMapping spearLungeKey;
    private static KeyMapping pearlComboKey;

    private static int previousSlot = -1;

    // Pearl + Wind Charge Combo state
    private static int windChargeDelayTicks = -1;
    private static int comboOriginalSlot = -1;

    // Auto Water Bucket (MLG) state
    private static boolean placedMlgWater = false;
    private static int mlgPickupDelay = -1;

    // 1.21.11 Lunge Enchantment key
    private static final ResourceKey<Enchantment> LUNGE_ENCHANT =
            ResourceKey.create(Registries.ENCHANTMENT, Identifier.withDefaultNamespace("lunge"));

    @Override
    public void onInitializeClient() {
        spearLungeKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "Spear Lunge",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_V,
                KeyMapping.Category.MISC
        ));

        pearlComboKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "Pearl + Wind Charge Combo",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_B,
                KeyMapping.Category.MISC
        ));

        // 1. Auto Mace (Player + Mob အကုန်) + Stun Slam (Player Shield)
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (!world.isClientSide()) return InteractionResult.PASS;

            Minecraft client = Minecraft.getInstance();
            if (client.player == null || client.getConnection() == null) return InteractionResult.PASS;

            if (!(entity instanceof LivingEntity livingTarget)) return InteractionResult.PASS;

            int currentSlot = player.getInventory().getSelectedSlot();

            // Stun Slam: Player က Shield ကာထားရင် Axe ကို အရင် swap ပြီး shield ခွဲမယ်
            if (livingTarget instanceof Player target && target.isBlocking()) {
                int axeSlot = findAxeSlot(player.getInventory());
                if (axeSlot != -1 && axeSlot != currentSlot) {
                    previousSlot = currentSlot;
                    swapSlot(client, axeSlot);
                    return InteractionResult.PASS;
                }
            }

            // လေထဲမှာ ရှိနေချိန် (Player ရော Mob ရော၊ ဘယ် item / လက်ဗလာ ဖြစ်ဖြစ်) အကောင်းဆုံး Mace swap မယ်
            if (!player.onGround()) {
                int bestMaceSlot = findBestMaceSlot(player.getInventory(), (float) player.fallDistance);
                if (bestMaceSlot != -1 && bestMaceSlot != currentSlot) {
                    previousSlot = currentSlot;
                    swapSlot(client, bestMaceSlot);
                }
            }
            return InteractionResult.PASS;
        });

        // 2. Tick Loop
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player == null || client.getConnection() == null || client.gameMode == null) {
                return;
            }

            if (previousSlot != -1) {
                swapSlot(client, previousSlot);
                previousSlot = -1;
            }

            // Spear Lunge (Flash Speed: 1 tick အတွင်း swap -> lunge -> မူလ slot ချက်ချင်းပြန်ပြောင်း)
            while (spearLungeKey.consumeClick()) {
                int spearSlot = findLungeSpearSlot(client.player.getInventory());
                if (spearSlot != -1) {
                    int originalSlot = client.player.getInventory().getSelectedSlot();
                    if (originalSlot != spearSlot) {
                        swapSlot(client, spearSlot);
                    }
                    client.player.swing(InteractionHand.MAIN_HAND);
                    client.gameMode.attack(
                            client.player,
                            client.crosshairPickEntity != null ? client.crosshairPickEntity : client.player
                    );
                    if (originalSlot != spearSlot) {
                        swapSlot(client, originalSlot);
                    }
                }
            }

            // Pearl + Wind Charge Combo (B ခလုတ်)
            while (pearlComboKey.consumeClick()) {
                startPearlWindChargeCombo(client);
            }
            if (windChargeDelayTicks > 0) {
                windChargeDelayTicks--;
            } else if (windChargeDelayTicks == 0) {
                windChargeDelayTicks = -1;
                fireWindCharge(client);
            }

            // Auto Water Bucket (MLG)
            handleAutoWaterBucket(client);
        });
    }

    private void startPearlWindChargeCombo(Minecraft client) {
        if (client.player == null || client.gameMode == null) return;

        int pearlSlot = findItemSlot(client.player.getInventory(), Items.ENDER_PEARL);
        int windChargeSlot = findItemSlot(client.player.getInventory(), Items.WIND_CHARGE);
        if (pearlSlot == -1 || windChargeSlot == -1) return;

        comboOriginalSlot = client.player.getInventory().getSelectedSlot();
        if (comboOriginalSlot != pearlSlot) {
            swapSlot(client, pearlSlot);
        }
        client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
        windChargeDelayTicks = 2;
    }

    private void fireWindCharge(Minecraft client) {
        if (client.player == null || client.gameMode == null) return;

        int windChargeSlot = findItemSlot(client.player.getInventory(), Items.WIND_CHARGE);
        if (windChargeSlot != -1) {
            if (client.player.getInventory().getSelectedSlot() != windChargeSlot) {
                swapSlot(client, windChargeSlot);
            }
            client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
        }

        if (comboOriginalSlot != -1) {
            previousSlot = comboOriginalSlot;
            comboOriginalSlot = -1;
        }
    }

    private void handleAutoWaterBucket(Minecraft client) {
        if (client.player == null || client.level == null || client.gameMode == null) return;

        if (placedMlgWater) {
            if (mlgPickupDelay > 0) {
                mlgPickupDelay--;
                return;
            }
            if (client.player.getMainHandItem().is(Items.BUCKET)) {
                client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
            }
            placedMlgWater = false;
            mlgPickupDelay = -1;
            return;
        }

        if (!client.player.getMainHandItem().is(Items.WATER_BUCKET)) return;
        if (client.player.onGround() || client.player.fallDistance <= 3.0 || client.player.isInWater()) {
            return;
        }

        Vec3 pos = client.player.position();
        Vec3 vel = client.player.getDeltaMovement();
        BlockPos landingBlock = null;

        for (int tick = 0; tick < 20; tick++) {
            pos = pos.add(vel);
            vel = vel.scale(0.98).add(0, -0.08, 0);

            BlockPos checkPos = BlockPos.containing(pos).below();
            if (!client.level.getBlockState(checkPos).isAir()
                    && !client.level.getBlockState(checkPos).getCollisionShape(client.level, checkPos).isEmpty()) {
                landingBlock = checkPos;
                break;
            }
        }

        if (landingBlock == null) return;

        Vec3 targetPos = Vec3.atCenterOf(landingBlock).add(0, 0.5, 0);
        Vec3 eyePos = client.player.getEyePosition();
        if (eyePos.distanceTo(targetPos) <= 4.5) {
            double dx = targetPos.x - eyePos.x;
            double dy = targetPos.y - eyePos.y;
            double dz = targetPos.z - eyePos.z;
            double horizDist = Math.sqrt(dx * dx + dz * dz);

            float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizDist));

            client.player.setYRot(Mth.wrapDegrees(yaw));
            client.player.setXRot(Mth.clamp(pitch, -90.0f, 90.0f));

            client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
            placedMlgWater = true;
            mlgPickupDelay = 1;
        }
    }

    private void swapSlot(Minecraft client, int slot) {
        if (client.player == null || client.getConnection() == null) return;
        client.player.getInventory().setSelectedSlot(slot);
        client.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
    }

    private int findItemSlot(Inventory inv, Item item) {
        for (int i = 0; i < 9; i++) {
            if (inv.getItem(i).is(item)) return i;
        }
        return -1;
    }

    private int findAxeSlot(Inventory inv) {
        for (int i = 0; i < 9; i++) {
            if (inv.getItem(i).is(ItemTags.AXES)) return i;
        }
        return -1;
    }

    private int findLungeSpearSlot(Inventory inv) {
        int bestSlot = -1;
        int bestLungeLevel = 0;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) continue;
            int lungeLevel = getEnchantLevel(stack, LUNGE_ENCHANT);
            if (lungeLevel > bestLungeLevel) {
                bestLungeLevel = lungeLevel;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    private int findBestMaceSlot(Inventory inv, float fallDistance) {
        int bestSlot = -1;
        double bestScore = -1;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.is(Items.MACE)) continue;

            int density = getEnchantLevel(stack, Enchantments.DENSITY);
            int breach = getEnchantLevel(stack, Enchantments.BREACH);
            int windBurst = getEnchantLevel(stack, Enchantments.WIND_BURST);

            double score = 10.0;
            if (fallDistance > 1.5f) {
                score += (density * 20.0) + (windBurst * 5.0) + (breach * 2.0);
            } else {
                score += (breach * 20.0) + (density * 2.0) + (windBurst * 1.0);
            }

            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    private int getEnchantLevel(ItemStack stack, ResourceKey<Enchantment> target) {
        ItemEnchantments enchants = stack.get(DataComponents.ENCHANTMENTS);
        if (enchants == null) return 0;

        for (Holder<Enchantment> entry : enchants.keySet()) {
            if (entry.is(target)) {
                return enchants.getLevel(entry);
            }
        }
        return 0;
    }
}
