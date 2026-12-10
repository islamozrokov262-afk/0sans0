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
    
    private static int openDelay = 0;
    private static int openTimeout = 0;
    private static int depositDelay = 0; 
    
    private static int stallTicks = 0;
    private static int idleCooldown = 0;
    private static int backTimeout = 0;
    private static int walkTimeout = 0;
    
    // Для паузы автофарма
    private static int pendingKeyRelease = 0;
    private static boolean autofarmPaused = false;

    public static void onTick(MinecraftClient mc) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) {
            resetState();
            return;
        }
        
        // Отпускаем кнопку через 2 тика после нажатия
        if (pendingKeyRelease > 0) {
            pendingKeyRelease--;
            if (pendingKeyRelease == 0 && AutoDepositMod.autofarmToggleKey != null) {
                AutoDepositMod.autofarmToggleKey.setPressed(false);
            }
        }
        
        if (idleCooldown > 0) {
            idleCooldown--;
            return;
        }

        try {
            switch (state) {
                case IDLE:
                    if (isInventoryFull(mc)) {
                        if (!AutoDepositMod.hasChest) {
                            mc.player.sendMessage(net.minecraft.text.Text.literal("§cСундук не отмечен! /autodeposit setchest"), true);
                            idleCooldown = 200;
                            return;
                        }
                        
                        startPos = mc.player.getBlockPos();
                        BlockPos center = new BlockPos(AutoDepositMod.chestX, AutoDepositMod.chestY, AutoDepositMod.chestZ);
                        
                        targetChests = scanForContainers(mc, center, 4);
                        targetChests.sort((a, b) -> Double.compare(mc.player.getBlockPos().getSquaredDistance(a), mc.player.getBlockPos().getSquaredDistance(b)));

                        if (targetChests.isEmpty()) {
                            mc.player.sendMessage(net.minecraft.text.Text.literal("§cСундуков нет в радиусе 4 блоков!"), true);
                            idleCooldown = 200;
                            return;
                        }

                        // ВЫКЛЮЧАЕМ АВТОФАРМ (нажимаем кнопку)
                        pressAutofarmKey();
                        autofarmPaused = true;
                        
                        mc.player.sendMessage(net.minecraft.text.Text.literal("§aНайдено сундуков: " + targetChests.size() + ". Автофарм на паузе."), true);
                        currentChestIndex = 0;
                        walkTimeout = 0;
                        goToChest(currentChestIndex);
                        state = State.GO_TO_CHEST;
                    }
                    break;

                case GO_TO_CHEST:
                    // Форсируем отпускание клавиш движения, чтобы автофарм не мешал
                    mc.options.forwardKey.setPressed(false);
                    mc.options.jumpKey.setPressed(false);
                    mc.options.sprintKey.setPressed(false);
                    
                    if (targetChests.isEmpty()) {
                        state = State.GO_BACK;
                        return;
                    }
                    BlockPos chestPos = targetChests.get(currentChestIndex);
                    
                    walkTimeout++;
                    if (walkTimeout > 200) {
                        mc.player.sendMessage(net.minecraft.text.Text.literal("§cНе могу дойти до сундука. Пропускаю."), true);
                        cancelBaritone();
                        skipToNextChest(mc);
                        return;
                    }

                    if (mc.player.getBlockPos().getSquaredDistance(chestPos) < 12.0) {
                        cancelBaritone();
                        openDelay = 2; 
                        openTimeout = 20; 
                        walkTimeout = 0;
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
                        depositDelay = 0; 
                        stallTicks = 0;
                        state = State.DEPOSITING;
                    }
                    break;

                case DEPOSITING:
                    if (mc.currentScreen instanceof net.minecraft.client.gui.screen.ingame.HandledScreen<?> screen) {
                        
                        int chestSize = screen.getScreenHandler().slots.size() - 36;
                        
                        // Мгновенная проверка заполненности сундука
                        boolean isChestFull = true;
                        for (int i = 0; i < chestSize; i++) {
                            if (screen.getScreenHandler().slots.get(i).getStack().isEmpty()) {
                                isChestFull = false;
                                break;
                            }
                        }
                        
                        if (isChestFull) {
                            mc.player.sendMessage(net.minecraft.text.Text.literal("§eСундук полон! Ищу следующий..."), true);
                            skipToNextChest(mc);
                            return;
                        }

                        if (depositDelay > 0) {
                            depositDelay--;
                            return;
                        }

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
                            int screenSlot = slotToDeposit < 9 ? chestSize + 27 + slotToDeposit : chestSize + (slotToDeposit - 9);
                            
                            mc.interactionManager.clickSlot(screen.getScreenHandler().syncId, screenSlot, 0, SlotActionType.QUICK_MOVE, mc.player);
                            
                            depositDelay = 3; 
                            stallTicks = 0;
                        } else {
                            // ВСЁ СГРУЖЕНО - идем обратно
                            mc.player.closeHandledScreen();
                            if (startPos != null) setBaritoneGoal(startPos.getX(), startPos.getY(), startPos.getZ());
                            backTimeout = 0;
                            state = State.GO_BACK;
                        }
                    } else {
                        resetState();
                        if (startPos != null) setBaritoneGoal(startPos.getX(), startPos.getY(), startPos.getZ());
                        backTimeout = 0;
                        state = State.GO_BACK;
                    }
                    break;

                case GO_BACK:
                    // Форсируем отпускание клавиш во время возврата
                    mc.options.forwardKey.setPressed(false);
                    mc.options.jumpKey.setPressed(false);
                    mc.options.sprintKey.setPressed(false);
                    
                    backTimeout++;
                    if (startPos != null && mc.player.getBlockPos().getSquaredDistance(startPos) < 4) {
                        cancelBaritone();
                        // ВКЛЮЧАЕМ АВТОФАРМ ОБРАТНО
                        pressAutofarmKey();
                        autofarmPaused = false;
                        resetState();
                    } else if (backTimeout > 200) {
                        cancelBaritone();
                        // ВКЛЮЧАЕМ АВТОФАРМ ОБРАТНО
                        pressAutofarmKey();
                        autofarmPaused = false;
                        resetState();
                    }
                    break;
            }
        } catch (Exception e) {
            resetState();
        }
    }
    
    // Нажимает кнопку автофарма (симулирует)
    private static void pressAutofarmKey() {
        if (AutoDepositMod.autofarmToggleKey != null) {
            AutoDepositMod.autofarmToggleKey.setPressed(true);
            pendingKeyRelease = 2; // Отпустим через 2 тика
        }
    }

    public static void resetState() {
        state = State.IDLE;
        startPos = null;
        if (targetChests != null) targetChests.clear();
        currentChestIndex = 0;
        openDelay = 0;
        openTimeout = 0;
        depositDelay = 0;
        stallTicks = 0;
        backTimeout = 0;
        walkTimeout = 0;
    }

    public static void forceReset() {
        resetState();
        idleCooldown = 0;
        // Если автофарм был на паузе - включаем
        if (autofarmPaused) {
            pressAutofarmKey();
            autofarmPaused = false;
        }
    }

    private static boolean isInventoryFull(MinecraftClient mc) {
        int emptySlots = 0;
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getStack(i).isEmpty()) emptySlots++;
        }
        
        if (emptySlots <= 3) {
            for (int i = 0; i < 36; i++) {
                if (!AutoDepositMod.favoriteSlots.contains(i) && !mc.player.getInventory().getStack(i).isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void skipToNextChest(MinecraftClient mc) {
        if (mc.currentScreen != null) mc.player.closeHandledScreen();
        
        if (currentChestIndex < targetChests.size() - 1) {
            currentChestIndex++;
            mc.player.sendMessage(net.minecraft.text.Text.literal("§eИду к следующему сундуку (" + (currentChestIndex + 1) + "/" + targetChests.size() + ")..."), true);
            walkTimeout = 0;
            goToChest(currentChestIndex);
            state = State.GO_TO_CHEST;
        } else {
            mc.player.sendMessage(net.minecraft.text.Text.literal("§cВсе сундуки полны. Отдыхаю 10 секунд..."), true);
            idleCooldown = 200;
            if (startPos != null) setBaritoneGoal(startPos.getX(), startPos.getY(), startPos.getZ());
            backTimeout = 0;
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
