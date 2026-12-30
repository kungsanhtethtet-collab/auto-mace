package com.yourname.automace.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

public class AutoMaceClient implements ClientModInitializer {
    private static KeyBinding spearLungeKey;
    private static KeyBinding pearlComboKey;

    private static int previousSlot = -1;

    // Pearl + Wind Charge Combo state
    private static int windChargeDelayTicks = -1;
    private static int comboOriginalSlot = -1;

    // Auto Water Bucket (MLG) state
    private static boolean placedMlgWater = false;
    private static int mlgPickupDelay = -1;

    // 1.21.11 Lunge Enchantment key
    private static final RegistryKey<Enchantment> LUNGE_ENCHANT =
            RegistryKey.of(RegistryKeys.ENCHANTMENT, Identifier.ofVanilla("lunge"));

    @Override
    public void onInitializeClient() {
        spearLungeKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "Spear Lunge",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_V,
                "Auto Mace Mod"
        ));

        pearlComboKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "Pearl + Wind Charge Combo",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_B,
                "Auto Mace Mod"
        ));

        // 1. Auto Mace (Player + Mob အကုန်) + Stun Slam (Player Shield)
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (!world.isClient) return ActionResult.PASS;

            MinecraftClient client = MinecraftClient.getInstance();
            if (client.player == null || client.getNetworkHandler() == null) return ActionResult.PASS;

            if (!(entity instanceof LivingEntity livingTarget)) return ActionResult.PASS;

            int currentSlot = player.getInventory().selectedSlot;

            // Stun Slam: Player က Shield ကာထားရင် Axe ကို အရင် swap ပြီး shield ခွဲမယ်
            if (livingTarget instanceof PlayerEntity target && target.isBlocking()) {
                int axeSlot = findAxeSlot(player.getInventory());
                if (axeSlot != -1 && axeSlot != currentSlot) {
                    previousSlot = currentSlot;
                    swapSlot(client, axeSlot);
                    return ActionResult.PASS;
                }
            }

            // လေထဲမှာ ရှိနေချိန် (Player ရော Mob ရော၊ ဘယ် item / လက်ဗလာ ဖြစ်ဖြစ်) အကောင်းဆုံး Mace swap မယ်
            if (!player.isOnGround()) {
                int bestMaceSlot = findBestMaceSlot(player.getInventory(), player.fallDistance);
                if (bestMaceSlot != -1 && bestMaceSlot != currentSlot) {
                    previousSlot = currentSlot;
                    swapSlot(client, bestMaceSlot);
                }
            }
            return ActionResult.PASS;
        });

        // 2. Tick Loop
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player == null || client.getNetworkHandler() == null || client.interactionManager == null) {
                return;
            }

            if (previousSlot != -1) {
                swapSlot(client, previousSlot);
                previousSlot = -1;
            }

            // Spear Lunge (Flash Speed: 1 tick အတွင်း swap -> lunge -> မူလ slot ချက်ချင်းပြန်ပြောင်း)
            while (spearLungeKey.wasPressed()) {
                int spearSlot = findLungeSpearSlot(client.player.getInventory());
                if (spearSlot != -1) {
                    int originalSlot = client.player.getInventory().selectedSlot;
                    if (originalSlot != spearSlot) {
                        swapSlot(client, spearSlot);
                    }
                    client.player.swingHand(Hand.MAIN_HAND);
                    client.interactionManager.attackEntity(
                            client.player,
                            client.targetedEntity != null ? client.targetedEntity : client.player
                    );
                    if (originalSlot != spearSlot) {
                        swapSlot(client, originalSlot);
                    }
                }
            }

            // Pearl + Wind Charge Combo (B ခလုတ်)
            while (pearlComboKey.wasPressed()) {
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

    private void startPearlWindChargeCombo(MinecraftClient client) {
        if (client.player == null || client.interactionManager == null) return;

        int pearlSlot = findItemSlot(client.player.getInventory(), Items.ENDER_PEARL);
        int windChargeSlot = findItemSlot(client.player.getInventory(), Items.WIND_CHARGE);
        if (pearlSlot == -1 || windChargeSlot == -1) return;

        comboOriginalSlot = client.player.getInventory().selectedSlot;
        if (client.player.getInventory().selectedSlot != pearlSlot) {
            swapSlot(client, pearlSlot);
        }
        client.interactionManager.interactItem(client.player, Hand.MAIN_HAND);
        windChargeDelayTicks = 2;
    }

    private void fireWindCharge(MinecraftClient client) {
        if (client.player == null || client.interactionManager == null) return;

        int windChargeSlot = findItemSlot(client.player.getInventory(), Items.WIND_CHARGE);
        if (windChargeSlot != -1) {
            if (client.player.getInventory().selectedSlot != windChargeSlot) {
                swapSlot(client, windChargeSlot);
            }
            client.interactionManager.interactItem(client.player, Hand.MAIN_HAND);
        }

        if (comboOriginalSlot != -1) {
            previousSlot = comboOriginalSlot;
            comboOriginalSlot = -1;
        }
    }

    private void handleAutoWaterBucket(MinecraftClient client) {
        if (client.player == null || client.world == null || client.interactionManager == null) return;

        if (placedMlgWater) {
            if (mlgPickupDelay > 0) {
                mlgPickupDelay--;
                return;
            }
            if (client.player.getMainHandStack().isOf(Items.BUCKET)) {
                client.interactionManager.interactItem(client.player, Hand.MAIN_HAND);
            }
            placedMlgWater = false;
            mlgPickupDelay = -1;
            return;
        }

        if (!client.player.getMainHandStack().isOf(Items.WATER_BUCKET)) return;
        if (client.player.isOnGround() || client.player.fallDistance <= 3.0f || client.player.isTouchingWater()) {
            return;
        }

        Vec3d pos = client.player.getPos();
        Vec3d vel = client.player.getVelocity();
        BlockPos landingBlock = null;

        for (int tick = 0; tick < 20; tick++) {
            pos = pos.add(vel);
            vel = vel.multiply(0.98).add(0, -0.08, 0);

            BlockPos checkPos = BlockPos.ofFloored(pos).down();
            if (!client.world.getBlockState(checkPos).isAir()
                    && !client.world.getBlockState(checkPos).getCollisionShape(client.world, checkPos).isEmpty()) {
                landingBlock = checkPos;
                break;
            }
        }

        if (landingBlock == null) return;

        Vec3d targetPos = Vec3d.ofCenter(landingBlock).add(0, 0.5, 0);
        Vec3d eyePos = client.player.getEyePos();
        if (eyePos.distanceTo(targetPos) <= 4.5) {
            double dx = targetPos.x - eyePos.x;
            double dy = targetPos.y - eyePos.y;
            double dz = targetPos.z - eyePos.z;
            double horizDist = Math.sqrt(dx * dx + dz * dz);

            float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizDist));

            client.player.setYaw(MathHelper.wrapDegrees(yaw));
            client.player.setPitch(MathHelper.clamp(pitch, -90.0f, 90.0f));

            client.interactionManager.interactItem(client.player, Hand.MAIN_HAND);
            placedMlgWater = true;
            mlgPickupDelay = 1;
        }
    }

    private void swapSlot(MinecraftClient client, int slot) {
        if (client.player == null || client.getNetworkHandler() == null) return;
        client.player.getInventory().selectedSlot = slot;
        client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(slot));
    }

    private int findItemSlot(PlayerInventory inv, Item item) {
        for (int i = 0; i < 9; i++) {
            if (inv.getStack(i).isOf(item)) return i;
        }
        return -1;
    }

    private int findAxeSlot(PlayerInventory inv) {
        for (int i = 0; i < 9; i++) {
            if (inv.getStack(i).isIn(ItemTags.AXES)) return i;
        }
        return -1;
    }

    private int findLungeSpearSlot(PlayerInventory inv) {
        int bestSlot = -1;
        int bestLungeLevel = 0;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = inv.getStack(i);
            if (stack.isEmpty()) continue;
            int lungeLevel = getEnchantLevel(stack, LUNGE_ENCHANT);
            if (lungeLevel > bestLungeLevel) {
                bestLungeLevel = lungeLevel;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    private int findBestMaceSlot(PlayerInventory inv, float fallDistance) {
        int bestSlot = -1;
        double bestScore = -1;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = inv.getStack(i);
            if (!stack.isOf(Items.MACE)) continue;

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

    private int getEnchantLevel(ItemStack stack, RegistryKey<Enchantment> target) {
        ItemEnchantmentsComponent enchants = stack.get(DataComponentTypes.ENCHANTMENTS);
        if (enchants == null) return 0;

        for (RegistryEntry<Enchantment> entry : enchants.getEnchantments()) {
            if (entry.matchesKey(target)) {
                return enchants.getLevel(entry);
            }
        }
        return 0;
    }
}
