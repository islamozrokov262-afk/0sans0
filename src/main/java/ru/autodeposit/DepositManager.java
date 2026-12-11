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
    
    private static boolean autofarmPaused = false;

    public static void onTick(MinecraftClient mc) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) {
            resetState();
            return;
        }

        // Если мы не в IDLE, замораживаем ввод от автофарма (Вариант 4)
        if (state != State.IDLE) {
            mc.player.input.movementForward = 0;
            mc.player.input.movementSideways = 0;
            mc.player.input.jumping = false;
            mc.player.input.sneaking = false;
        }

        // Проверяем, не нажал ли пользователь кнопку автофарма (через миксин)
        if (AutoDepositMod.autofarmKeyWasPressed) {
            AutoDepositMod.autofarmKeyWasPressed = false; // Сбрасываем флаг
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
                            mc.player.sendMessage(net.minecraft.text.Text.literal("§cСундук не отмечен!"), true);
                            idleCooldown = 200;
                            return;
                        }
                        
                        startPos = mc.player.getBlockPos();
                        BlockPos center = new BlockPos(AutoDepositMod.chestX, AutoDepositMod.chestY, AutoDepositMod.chestZ);
                        
                        targetChests = scanForContainers(mc, center, 4);
                        targetChests.sort((a, b) -> Double.compare(mc.player.getBlockPos().getSquaredDistance(a), mc.player.getBlockPos().getSquaredDistance(b)));

                        if (targetChests.isEmpty()) {
                            mc.player.sendMessage(net.minecraft.text.Text.literal("§cСундуков нет в радиусе 4!"), true);
                            idleCooldown = 200;
                            return;
                        }

                        // Нажимаем кнопку автофарма (Выключить)
                        pressAutofarmKey();
                        autofarmPaused = true;
                        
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
                        
                        boolean isChestFull = true;
                        for (int i = 0; i < chestSize; i++) {
                            if (screen.getScreenHandler().slots.get(i).getStack().isEmpty()) {
                                isChestFull = false;
                                break;
                            }
                        }
                        
                        if (isChestFull) {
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
                            pressAutofarmKey(); // Включаем автофарм обратно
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
    
    // Имитация реального нажатия клавиши
    private static void pressAutofarmKey() {
        if (AutoDepositMod.autofarmToggleKey != null) {
            // Вызываем onKeyPressed для ванильных биндов
            net.minecraft.client.option.KeyBinding.onKeyPressed(AutoDepositMod.autofarmToggleKey.getDefaultKey());
        }
    }

    // ... (Остальные методы: resetState, forceReset, isInventoryFull, skipToNextChest, lookAt, goToChest, scanForContainers, isContainer, setBaritoneGoal, cancelBaritone - оставляем как в прошлом файле)
    // Вставь их сюда (они не изменились).
}
