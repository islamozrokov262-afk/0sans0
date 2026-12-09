package ru.autodeposit;

import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

public class DepositManager {
    private enum State { IDLE, GO_TO_CHEST, DEPOSITING, GO_BACK }
    private static State state = State.IDLE;
    private static BlockPos startPos = null;

    private static List<BlockPos> targetChests = new ArrayList<>();
    private static int currentChestIndex = 0;

    public static void onTick(MinecraftClient mc) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;

        switch (state) {
            case IDLE:
                if (isInventoryFull(mc)) {
                    if (!AutoDepositMod.hasChest) {
                        mc.player.sendMessage(net.minecraft.text.Text.literal("§cИнвентарь полон, но зона не отмечена! /autodeposit setchest"), true);
                        return;
                    }
                    startPos = mc.player.getBlockPos();

                    BlockPos center = new BlockPos(AutoDepositMod.chestX, AutoDepositMod.chestY, AutoDepositMod.chestZ);
                    targetChests = scanForContainers(mc, center, 10);
                    targetChests.sort((a, b) -> Double.compare(mc.player.getBlockPos().getSquaredDistance(a), mc.player.getBlockPos().getSquaredDistance(b)));

                    if (targetChests.isEmpty()) {
                        mc.player.sendMessage(net.minecraft.text.Text.literal("§cВ радиусе 10 блоков нет сундуков/бочек!"), true);
                        return;
                    }

                    currentChestIndex = 0;
                    goToChest(currentChestIndex);
                    state = State.GO_TO_CHEST;
                }
                break;

            case GO_TO_CHEST:
                if (targetChests.isEmpty()) {
                    state = State.GO_BACK;
                    return;
                }
                BlockPos chestPos = targetChests.get(currentChestIndex);
                if (mc.player.getBlockPos().getSquaredDistance(chestPos) < 9) {
                    cancelBaritone();
                    openChest(mc, chestPos);
                    state = State.DEPOSITING;
                }
                break;

            case DEPOSITING:
                if (mc.currentScreen instanceof net.minecraft.client.gui.screen.ingame.HandledScreen<?> screen) {
                    for (int i = 0; i < 36; i++) {
                        if (!AutoDepositMod.favoriteSlots.contains(i)) {
                            ItemStack stack = mc.player.getInventory().getStack(i);
                            if (!stack.isEmpty()) {
                                int screenSlot = i < 9 ? 54 + i : 27 + (i - 9);
                                mc.interactionManager.clickSlot(screen.getScreenHandler().syncId, screenSlot, 0, SlotActionType.QUICK_MOVE, mc.player);
                            }
                        }
                    }
                    mc.player.closeHandledScreen();

                    boolean hasLeftoverItems = false;
                    for (int i = 0; i < 36; i++) {
                        if (!AutoDepositMod.favoriteSlots.contains(i) && !mc.player.getInventory().getStack(i).isEmpty()) {
                            hasLeftoverItems = true;
                            break;
                        }
                    }

                    if (hasLeftoverItems && currentChestIndex < targetChests.size() - 1) {
                        currentChestIndex++;
                        goToChest(currentChestIndex);
                        state = State.GO_TO_CHEST;
                    } else {
                        if (startPos != null) {
                            setBaritoneGoal(startPos.getX(), startPos.getY(), startPos.getZ());
                        }
                        state = State.GO_BACK;
                    }
                } else if (mc.currentScreen == null) {
                    if (currentChestIndex < targetChests.size() - 1) {
                        currentChestIndex++;
                        goToChest(currentChestIndex);
                        state = State.GO_TO_CHEST;
                    } else {
                        state = State.GO_BACK;
                    }
                }
                break;

            case GO_BACK:
                if (startPos != null && mc.player.getBlockPos().getSquaredDistance(startPos) < 4) {
                    cancelBaritone();
                    state = State.IDLE;
                    startPos = null;
                    targetChests.clear();
                }
                break;
        }
    }

    private static void goToChest(int index) {
        BlockPos pos = targetChests.get(index);
        setBaritoneGoal(pos.getX(), pos.getY(), pos.getZ());
    }

    private static List<BlockPos> scanForContainers(MinecraftClient mc, BlockPos center, int radius) {
        List<BlockPos> found = new ArrayList<>();
        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    BlockPos pos = center.add(x, y, z);
                    Block block = mc.world.getBlockState(pos).getBlock();
                    if (isContainer(block)) {
                        found.add(pos);
                    }
                }
            }
        }
        return found;
    }

    private static boolean isContainer(Block block) {
        return block == Blocks.CHEST
            || block == Blocks.TRAPPED_CHEST
            || block == Blocks.BARREL
            || block == Blocks.SHULKER_BOX
            || block == Blocks.WHITE_SHULKER_BOX || block == Blocks.ORANGE_SHULKER_BOX
            || block == Blocks.MAGENTA_SHULKER_BOX || block == Blocks.LIGHT_BLUE_SHULKER_BOX
            || block == Blocks.YELLOW_SHULKER_BOX || block == Blocks.LIME_SHULKER_BOX
            || block == Blocks.PINK_SHULKER_BOX || block == Blocks.GRAY_SHULKER_BOX
            || block == Blocks.LIGHT_GRAY_SHULKER_BOX || block == Blocks.CYAN_SHULKER_BOX
            || block == Blocks.PURPLE_SHULKER_BOX || block == Blocks.BLUE_SHULKER_BOX
            || block == Blocks.BROWN_SHULKER_BOX || block == Blocks.GREEN_SHULKER_BOX
            || block == Blocks.RED_SHULKER_BOX || block == Blocks.BLACK_SHULKER_BOX;
    }

    private static boolean isInventoryFull(MinecraftClient mc) {
        int emptySlots = 0;
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getStack(i).isEmpty()) {
                emptySlots++;
            }
        }
        return emptySlots <= 3;
    }

    private static void openChest(MinecraftClient mc, BlockPos pos) {
        BlockHitResult hit = new BlockHitResult(Vec3d.ofCenter(pos), Direction.UP, pos, false);
        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
        mc.player.swingHand(Hand.MAIN_HAND);
    }

    private static void setBaritoneGoal(int x, int y, int z) {
        try {
            Class<?> apiClass = Class.forName("baritone.api.BaritoneAPI");
            Object provider = apiClass.getMethod("getProvider").invoke(null);
            Object primary = provider.getClass().getMethod("getPrimaryBaritone").invoke(provider);
            Object customGoalProcess = primary.getClass().getMethod("getCustomGoalProcess").invoke(primary);
            Class<?> goalBlockClass = Class.forName("baritone.api.pathing.goals.GoalBlock");
            Object goal = goalBlockClass.getConstructor(int.class, int.class, int.class).newInstance(x, y, z);
            customGoalProcess.getClass().getMethod("setGoalAndPath", Class.forName("baritone.api.pathing.goals.Goal")).invoke(customGoalProcess, goal);
        } catch (Exception e) {
            MinecraftClient.getInstance().player.sendMessage(net.minecraft.text.Text.literal("§cБаритон не найден!"), true);
        }
    }

    private static void cancelBaritone() {
        try {
            Class<?> apiClass = Class.forName("baritone.api.BaritoneAPI");
            Object provider = apiClass.getMethod("getProvider").invoke(null);
            Object primary = provider.getClass().getMethod("getPrimaryBaritone").invoke(provider);
            Object pathing = primary.getClass().getMethod("getPathingBehavior").invoke(primary);
            pathing.getClass().getMethod("cancelEverything").invoke(pathing);
        } catch (Exception ignored) {}
    }
}
