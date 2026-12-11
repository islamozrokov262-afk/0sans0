package ru.autodeposit.mixin;

import net.minecraft.client.Keyboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.autodeposit.AutoDepositMod;

@Mixin(Keyboard.class)
public class KeyboardMixin {

    // Перехватываем реальный клик, чтобы проверить, не наш ли это бинд
    @Inject(method = "onKey", at = @At("HEAD"), cancellable = true)
    private void onKey(long window, int key, int scancode, int action, int modifiers, CallbackInfo ci) {
        if (window == net.minecraft.client.MinecraftClient.getInstance().getWindow().getHandle() 
            && AutoDepositMod.autofarmToggleKey != null) {
            
            int bindKey = AutoDepositMod.autofarmToggleKey.getDefaultKey().getCode();
            
            // Если нажата наша кнопка автофарма
            if (key == bindKey) {
                // Возвращаем false, чтобы игра не обработала это как ванильную кнопку
                // Но мы дадим сигнал в наш менеджер
                if (action == 1) { // 1 = GLFW_PRESS
                    AutoDepositMod.autofarmKeyWasPressed = true;
                }
            }
        }
    }
}
