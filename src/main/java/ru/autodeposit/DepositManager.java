package ru.autodeposit;

import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.package ru.autodeposit;

import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.lang.reflect.Method;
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

    private static int idleCooldown = 0;
    private static int backTimeout = 0;
    private static int walkTimeout = 0;

    private static boolean autofarmPaused = false;

    public static void onTick(MinecraftClient mc) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) {
            resetState();
            return;
        }

        // Заморозка ввода от автофарма (1.21.4 использует PlayerInput)
        if (state != State.IDLE) {
            mc.player.input.movementForward = 0;
            mc.player.input.movementSideways = 0;
            // Оставляем только спринт, чтобы не сбивать ходьбу Баритона
            boolean sprint = mc.player.input.playerInput.sprint();
            mc.player.input.playerInput = new PlayerInput(false, false, false, false, false, false, sprint);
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

                        pressAutoFarmKey();
                        autofarmPaused = true;

                        mc.player.sendMessage(net.minecraft.text.Text.literal("§aНайдено сундуков: " + targetChests.size()), true);
                        currentChestIndex = 0;
                        walkTimeout = 0;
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

                    walkTimeout++;
                    // Увеличили таймаут до 600 тиков (30 секунд), чтобы Баритон успел дойти
                    if (walkTimeout > 600) {
                        mc.player.sendMessage(net.minecraft.text.Text.literal("§eНе смог дойти до сундука. Пропускаю."), true);
                        cancelBaritone();
                        skipToNextChest(mc);
                        return;
                    }

                    // Увеличили дистанцию до 20.0 (около 4.4 блоков), так как Баритон GoalNear останавливается в 2 блоках
                    if (mc.player.getBlockPos().getSquaredDistance(chestPos) < 20.0) {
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
                            // Проверяем, куда реально смотрит игрок (вместо хардкода Direction.UP)
                            if (mc.crosshairTarget instanceof BlockHitResult bhr && bhr.getBlockPos().equals(cPos)) {
                                mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, bhr);
                                mc.player.swingHand(Hand.MAIN_HAND);
                            }
                        }

                        openTimeout--;
                        // Даем 5 тиков (0.25 сек) после клика, чтобы экран успел открыться
                        if (openTimeout <= -5) {
                            skipToNextChest(mc);
                        }
                    } else {
                        depositDelay = 0;
                        state = State.DEPOSITING;
                    }
                    break;

                case DEPOSITING:
                    if (mc.currentScreen instanceof net.minecraft.client.gui.screen.ingame.HandledScreen<?> screen) {
                        int chestSize = screen.getScreenHandler().slots.size() - 36;
                        
                        boolean isChestFull = true;
                        for (int i = 0; i < chestSize; i++) {
                            if (screen.getScreenHandler().slots.get(i).getStack().isEmpty()) {
                                isChestFull = false;
                                break;
                            }
                        }

                        if (isChestFull) {
                            mc.player.sendMessage(net.minecraft.text.Text.literal("§eСундук полон! Иду к следующему..."), true);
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
                            depositDelay = 5; // Увеличили до 5 тиков, чтобы анти-чит не спалил спам
                        } else {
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
                    backTimeout++;
                    if (startPos != null && mc.player.getBlockPos().getSquaredDistance(startPos) < 4) {
                        cancelBaritone();
                        if (autofarmPaused) {
                            pressAutoFarmKey();
                            autofarmPaused = false;
                        }
                        resetState();
                    } else if (backTimeout > 300) { // Увеличили таймаут возврата
                        cancelBaritone();
                        if (autofarmPaused) {
                            pressAutoFarmKey();
                            autofarmPaused = false;
                        }
                        resetState();
                    }
                    break;
            }
        } catch (Exception e) {
            resetState();
        }
    }

    private static void pressAutoFarmKey() {
        if (AutoDepositMod.autofarmToggleKey != null) {
            int keyCode = AutoDepositMod.autofarmToggleKey.getDefaultKey().getCode();
            if (keyCode == -1) return; // Если кнопка не назначена
            
            try {
                // Симулируем сырое GLFW-событие через рефлексию метода onKey класса Keyboard
                Method onKey = net.minecraft.client.Keyboard.class.getDeclaredMethod("onKey", long.class, int.class, int.class, int.class, int.class);
                onKey.setAccessible(true);
                long window = MinecraftClient.getInstance().getWindow().getHandle();
                
                // Нажатие (GLFW_PRESS = 1)
                onKey.invoke(MinecraftClient.getInstance().keyboard, window, keyCode, 0, 1, 0);
                // Отпускание (GLFW_RELEASE = 0)
                onKey.invoke(MinecraftClient.getInstance().keyboard, window, keyCode, 0, 0, 0);
            } catch (Exception e) {
                e.printStackTrace();
            }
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
        backTimeout = 0;
        walkTimeout = 0;
    }

    public static void forceReset() {
        resetState();
        idleCooldown = 0;
        if (autofarmPaused) {
            pressAutoFarmKey();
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
            mc.player.sendMessage(net.minecraft.text.Text.literal("§eИду к следующему сундуку (" + (currentChestIndex + 1) + "/" + targetChests.size() + ")"), false);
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
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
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
            
            // ИСПОЛЬЗУЕМ GoalNear ВМЕСТО GoalBlock!
            Class<?> goalNearClass = Class.forName("baritone.api.pathing.goals.GoalNear");
            // Подойти на дистанцию 2 блока
            Object goal = goalNearClass.getConstructor(int.class, int.class, int.class, int.class)
                                         .newInstance(x, y, z, 2);
                                         
            customGoalProcess.getClass().getMethod("setGoalAndPath", Class.forName("baritone.api.pathing.goals.Goal"))
                                           .invoke(customGoalProcess, goal);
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
}package ru.autodeposit;

import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.lang.reflect.Method;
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

    private static int idleCooldown = 0;
    private static int backTimeout = 0;
    private static int walkTimeout = 0;

    private static boolean autofarmPaused = false;

    public static void onTick(MinecraftClient mc) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) {
            resetState();
            return;
        }

        // Заморозка ввода от автофарма (1.21.4 использует PlayerInput)
        if (state != State.IDLE) {
            mc.player.input.movementForward = 0;
            mc.player.input.movementSideways = 0;
            // Оставляем только спринт, чтобы не сбивать ходьбу Баритона
            boolean sprint = mc.player.input.playerInput.sprint();
            mc.player.input.playerInput = new PlayerInput(false, false, false, false, false, false, sprint);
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

                        pressAutoFarmKey();
                        autofarmPaused = true;

                        mc.player.sendMessage(net.minecraft.text.Text.literal("§aНайдено сундуков: " + targetChests.size()), true);
                        currentChestIndex = 0;
                        walkTimeout = 0;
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

                    walkTimeout++;
                    // Увеличили таймаут до 600 тиков (30 секунд), чтобы Баритон успел дойти
                    if (walkTimeout > 600) {
                        mc.player.sendMessage(net.minecraft.text.Text.literal("§eНе смог дойти до сундука. Пропускаю."), true);
                        cancelBaritone();
                        skipToNextChest(mc);
                        return;
                    }

                    // Увеличили дистанцию до 20.0 (около 4.4 блоков), так как Баритон GoalNear останавливается в 2 блоках
                    if (mc.player.getBlockPos().getSquaredDistance(chestPos) < 20.0) {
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
                            // Проверяем, куда реально смотрит игрок (вместо хардкода Direction.UP)
                            if (mc.crosshairTarget instanceof BlockHitResult bhr && bhr.getBlockPos().equals(cPos)) {
                                mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, bhr);
                                mc.player.swingHand(Hand.MAIN_HAND);
                            }
                        }

                        openTimeout--;
                        // Даем 5 тиков (0.25 сек) после клика, чтобы экран успел открыться
                        if (openTimeout <= -5) {
                            skipToNextChest(mc);
                        }
                    } else {
                        depositDelay = 0;
                        state = State.DEPOSITING;
                    }
                    break;

                case DEPOSITING:
                    if (mc.currentScreen instanceof net.minecraft.client.gui.screen.ingame.HandledScreen<?> screen) {
                        int chestSize = screen.getScreenHandler().slots.size() - 36;
                        
                        boolean isChestFull = true;
                        for (int i = 0; i < chestSize; i++) {
                            if (screen.getScreenHandler().slots.get(i).getStack().isEmpty()) {
                                isChestFull = false;
                                break;
                            }
                        }

                        if (isChestFull) {
                            mc.player.sendMessage(net.minecraft.text.Text.literal("§eСундук полон! Иду к следующему..."), true);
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
                            depositDelay = 5; // Увеличили до 5 тиков, чтобы анти-чит не спалил спам
                        } else {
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
                    backTimeout++;
                    if (startPos != null && mc.player.getBlockPos().getSquaredDistance(startPos) < 4) {
                        cancelBaritone();
                        if (autofarmPaused) {
                            pressAutoFarmKey();
                            autofarmPaused = false;
                        }
                        resetState();
                    } else if (backTimeout > 300) { // Увеличили таймаут возврата
                        cancelBaritone();
                        if (autofarmPaused) {
                            pressAutoFarmKey();
                            autofarmPaused = false;
                        }
                        resetState();
                    }
                    break;
            }
        } catch (Exception e) {
            resetState();
        }
    }

    private static void pressAutoFarmKey() {
        if (AutoDepositMod.autofarmToggleKey != null) {
            int keyCode = AutoDepositMod.autofarmToggleKey.getDefaultKey().getCode();
            if (keyCode == -1) return; // Если кнопка не назначена
            
            try {
                // Симулируем сырое GLFW-событие через рефлексию метода onKey класса Keyboard
                Method onKey = net.minecraft.client.Keyboard.class.getDeclaredMethod("onKey", long.class, int.class, int.class, int.class, int.class);
                onKey.setAccessible(true);
                long window = MinecraftClient.getInstance().getWindow().getHandle();
                
                // Нажатие (GLFW_PRESS = 1)
                onKey.invoke(MinecraftClient.getInstance().keyboard, window, keyCode, 0, 1, 0);
                // Отпускание (GLFW_RELEASE = 0)
                onKey.invoke(MinecraftClient.getInstance().keyboard, window, keyCode, 0, 0, 0);
            } catch (Exception e) {
                e.printStackTrace();
            }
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
        backTimeout = 0;
        walkTimeout = 0;
    }

    public static void forceReset() {
        resetState();
        idleCooldown = 0;
        if (autofarmPaused) {
            pressAutoFarmKey();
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
            mc.player.sendMessage(net.minecraft.text.Text.literal("§eИду к следующему сундуку (" + (currentChestIndex + 1) + "/" + targetChests.size() + ")"), false);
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
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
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
            
            // ИСПОЛЬЗУЕМ GoalNear ВМЕСТО GoalBlock!
            Class<?> goalNearClass = Class.forName("baritone.api.pathing.goals.GoalNear");
            // Подойти на дистанцию 2 блока
            Object goal = goalNearClass.getConstructor(int.class, int.class, int.class, int.class)
                                         .newInstance(x, y, z, 2);
                                         
            customGoalProcess.getClass().getMethod("setGoalAndPath", Class.forName("baritone.api.pathing.goals.Goal"))
                                           .invoke(customGoalProcess, goal);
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
}.BlockHitResult;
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

    private static int idleCooldown = 0;
    private static int backTimeout = 0;
    private static int walkTimeout = 0;

    private static boolean autofarmPaused = false;

    public static void onTick(MinecraftClient mc) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) {
            resetState();
            return;
        }

        // Заморозка ввода от автофарма (1.21.4 использует PlayerInput)
        if (state != State.IDLE) {
            mc.player.input.movementForward = 0;
            mc.player.input.movementSideways = 0;
            // Оставляем только спринт, чтобы не сбивать ходьбу Баритона
            boolean sprint = mc.player.input.playerInput.sprint();
            mc.player.input.playerInput = new PlayerInput(false, false, false, false, false, false, sprint);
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

                        pressAutofarmKey();
                        autofarmPaused = true;

                        mc.player.sendMessage(net.minecraft.text.Text.literal("§aНайдено сундуков: " + targetChests.size()), true);
                        currentChestIndex = 0;
                        walkTimeout = 0;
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
                        state = State.DEPOSITING;
                    }
                    break;

                case DEPOSITING:
                    if (mc.currentScreen instanceof net.minecraft.client.gui.screen.ingame.HandledScreen<?> screen) {
                        int chestSize = screen.getScreenHandler().slots.size() - 36;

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
                        } else {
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
                    backTimeout++;
                    if (startPos != null && mc.player.getBlockPos().getSquaredDistance(startPos) < 4) {
                        cancelBaritone();
                        if (autofarmPaused) {
                            pressAutofarmKey();
                            autofarmPaused = false;
                        }
                        resetState();
                    } else if (backTimeout > 200) {
                        cancelBaritone();
                        if (autofarmPaused) {
                            pressAutofarmKey();
                            autofarmPaused = false;
                        }
                        resetState();
                    }
                    break;
            }
        } catch (Exception e) {
            resetState();
        }
    }

    private static void pressAutofarmKey() {
        if (AutoDepositMod.autofarmToggleKey != null) {
            net.minecraft.client.option.KeyBinding.onKeyPressed(AutoDepositMod.autofarmToggleKey.getDefaultKey());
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
        backTimeout = 0;
        walkTimeout = 0;
    }

    public static void forceReset() {
        resetState();
        idleCooldown = 0;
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
