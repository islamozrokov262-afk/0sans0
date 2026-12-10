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
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

public class DepositManager {
    private enum State { IDLE, GO_TO_CHEST, OPENING_CHEST, DEPOSITING, GO_BACK }
    private static State state = State.IDLE;
    
    private static BlockPos startPos = null;
    private static List<BlockPos> targetChests = new ArrayList<>();
    private static int currentChestIndex = 0;
    
    // Таймеры
    private static int openDelay = 0;
    private static int openTimeout = 0;
    private static int depositDelay = 0; // Задержка для кликов по слотам

    public static void onTick(MinecraftClient mc) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;

        switch (state) {
            case IDLE:
                if (isInventoryFull(mc)) {
                    if (!AutoDepositMod.hasChest) return;
                    
                    startPos = mc.player.getBlockPos();
                    BlockPos center = new BlockPos(AutoDepositMod.chestX, AutoDepositMod.chestY, AutoDepositMod.chestZ);
                    
                    targetChests = scanForContainers(mc, center, 4);
                    targetChests.sort((a, b) -> Double.compare(mc.player.getBlockPos().getSquaredDistance(a), mc.player.getBlockPos().getSquaredDistance(b)));

                    if (targetChests.isEmpty()) {
                        mc.player.sendMessage(net.minecraft.text.Text.literal("§cСундуков нет в радиусе 4 блоков!"), true);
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
                
                if (mc.player.getBlockPos().getSquaredDistance(chestPos) < 12.0) {
                    cancelBaritone();
                    mc.options.forwardKey.setPressed(false);
                    mc.options.jumpKey.setPressed(false);
                    
                    openDelay = 2; 
                    openTimeout = 20; 
                    state = State.OPENING_CHEST;
                }
                break;

            case OPENING_CHEST:
                BlockPos cPos = targetChests.get(currentChestIndex);
                lookAt(mc, Vec3d.ofCenter(cPos)); 
                
                if (openDelay > 0) {
                    openDelay--;
                    return; 
                }

                if (mc.currentScreen == null) {
                    if (openTimeout == 20) { 
                        BlockHitResult hit = new BlockHitResult(Vec3d.ofCenter(cPos), Direction.UP, cPos, false);
                        mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
                        mc.player.swingHand(Hand.MAIN_HAND);
                    }
                    
                    openTimeout--;
                    
                    if (openTimeout <= 0) {
                        skipToNextChest(mc);
                    }
                } else {
                    depositDelay = 0; // Сбрасываем таймер кликов
                    state = State.DEPOSITING;
                }
                break;

            case DEPOSITING:
                if (mc.currentScreen instanceof net.minecraft.client.gui.screen.ingame.HandledScreen<?> screen) {
                    
                    // Если еще "кликаем" - ждем
                    if (depositDelay > 0) {
                        depositDelay--;
                        return;
                    }

                    // Ищем ПЕРВЫЙ слот, который НЕ в избранном и в котором есть предмет
                    int slotToDeposit = -1;
                    for (int i = 0; i < 36; i++) {
                        if (!AutoDepositMod.favoriteSlots.contains(i)) {
                            ItemStack stack = mc.player.getInventory().getStack(i);
                            if (!stack.isEmpty()) {
                                slotToDeposit = i;
                                break;
                            }
                        }
                    }

                    if (slotToDeposit != -1) {
                        // Кликаем только по ОДНОМУ слоту
                        int screenSlot = slotToDeposit < 9 ? 54 + slotToDeposit : 27 + (slotToDeposit - 9);
                        mc.interactionManager.clickSlot(screen.getScreenHandler().syncId, screenSlot, 0, SlotActionType.QUICK_MOVE, mc.player);
                        
                        // Ставим задержку в 2 тика (100 мс), чтобы сервер не спалил флуд
                        depositDelay = 2; 
                    } else {
                        // Если не осталось предметов для сдачи, закрываем сундук
                        mc.player.closeHandledScreen();
                        if (startPos != null) setBaritoneGoal(startPos.getX(), startPos.getY(), startPos.getZ());
                        state = State.GO_BACK;
                    }
                } else {
                    // Если экран внезапно закрылся (например, кто-то зашел в сундук)
                    if (startPos != null) setBaritoneGoal(startPos.getX(), startPos.getY(), startPos.getZ());
                    state = State.GO_BACK;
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

    private static void skipToNextChest(MinecraftClient mc) {
        if (currentChestIndex < targetChests.size() - 1) {
            currentChestIndex++;
            goToChest(currentChestIndex);
            state = State.GO_TO_CHEST;
        } else {
            if (startPos != null) setBaritoneGoal(startPos.getX(), startPos.getY(), startPos.getZ());
            state = State.GO_BACK;
        }
    }

    private static void lookAt(MinecraftClient mc, Vec3d target) {
        Vec3d eyes = mc.player.getEyePos();
        double dx = target.x - eyes.x;
        double dy = target.y - eyes.y;
        double dz = target.z - eyes.z;
        double dist = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0f);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, dist));
        mc.player.setYaw(MathHelper.lerp(0.4f, mc.player.getYaw(), yaw));
        mc.player.setPitch(MathHelper.lerp(0.4f, mc.player.getPitch(), pitch));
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
                    if (isContainer(mc.world.getBlockState(pos).getBlock())) {
                        found.add(pos);
                    }
                }
            }
        }
        return found;
    }

    private static boolean isContainer(Block block) {
        return block == Blocks.CHEST || block == Blocks.TRAPPED_CHEST || block == Blocks.BARREL 
            || block == Blocks.SHULKER_BOX || block == Blocks.WHITE_SHULKER_BOX || block == Blocks.ORANGE_SHULKER_BOX
            || block == Blocks.MAGENTA_SHULKER_BOX || block == Blocks.LIGHT_BLUE_SHULKER_BOX || block == Blocks.YELLOW_SHULKER_BOX 
            || block == Blocks.LIME_SHULKER_BOX || block == Blocks.PINK_SHULKER_BOX || block == Blocks.GRAY_SHULKER_BOX
            || block == Blocks.LIGHT_GRAY_SHULKER_BOX || block == Blocks.CYAN_SHULKER_BOX || block == Blocks.PURPLE_SHULKER_BOX 
            || block == Blocks.BLUE_SHULKER_BOX || block == Blocks.BROWN_SHULKER_BOX || block == Blocks.GREEN_SHULKER_BOX
            || block == Blocks.RED_SHULKER_BOX || block == Blocks.BLACK_SHULKER_BOX;
    }

    private static boolean isInventoryFull(MinecraftClient mc) {
        int emptySlots = 0;
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getStack(i).isEmpty()) emptySlots++;
        }
        return emptySlots <= 3;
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
        } catch (Exception ignored) {}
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
