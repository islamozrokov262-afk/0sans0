package ru.autodeposit;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import org.lwjgl.glfw.GLFW;

import java.util.HashSet;
import java.util.Set;

public class AutoDepositMod implements ClientModInitializer {
    public static Set<Integer> favoriteSlots = new HashSet<>();
    public static boolean enabled = true;
    public static int chestX, chestY, chestZ;
    public static boolean hasChest = false;
    
    public static KeyBinding autofarmToggleKey;
    public static boolean autofarmKeyWasPressed = false; // Флаг для миксина

    @Override
    public void onInitializeClient() {
        autofarmToggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autodeposit.autofarm_toggle",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_UNKNOWN,
                "category.autodeposit"
        ));

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            // ... (остальные команды: toggle, setchest, fav, reset - оставляем как было)
            dispatcher.register(ClientCommandManager.literal("autodeposit")
                .then(ClientCommandManager.literal("toggle").executes(context -> {
                    enabled = !enabled;
                    context.getSource().sendFeedback(Text.literal("AutoDeposit: " + (enabled ? "§aON" : "§cOFF")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("setchest").executes(context -> {
                    var target = context.getSource().getPlayer().raycast(5.0, 1.0f, false);
                    if (target instanceof BlockHitResult blockHit) {
                        chestX = blockHit.getBlockPos().getX();
                        chestY = blockHit.getBlockPos().getY();
                        chestZ = blockHit.getBlockPos().getZ();
                        hasChest = true;
                        context.getSource().sendFeedback(Text.literal("Сундук отмечен: " + chestX + ", " + chestY + ", " + chestZ));
                    } else {
                        context.getSource().sendFeedback(Text.literal("§cПосмотри на сундук!"));
                    }
                    return 1;
                }))
                .then(ClientCommandManager.literal("fav")
                    .then(ClientCommandManager.argument("slot", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 35))
                        .executes(context -> {
                            int slot = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "slot");
                            if (favoriteSlots.contains(slot)) {
                                favoriteSlots.remove(slot);
                                context.getSource().sendFeedback(Text.literal("Слот " + slot + " убран из избранного."));
                            } else {
                                favoriteSlots.add(slot);
                                context.getSource().sendFeedback(Text.literal("Слот " + slot + " добавлен в избранное."));
                            }
                            return 1;
                        })
                    )
                )
                .then(ClientCommandManager.literal("reset").executes(context -> {
                    DepositManager.forceReset();
                    context.getSource().sendFeedback(Text.literal("§aAutoDeposit: Цикл сброшен!"));
                    return 1;
                }))
            );
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (enabled) {
                DepositManager.onTick(client);
            }
        });
    }
}
