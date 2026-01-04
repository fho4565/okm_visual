package org.xiyu.yee.onekeyminer_chainable_visual.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import org.lwjgl.glfw.GLFW;
import org.xiyu.yee.onekeyminer_chainable_visual.OnekeyminerChainableVisual;

@EventBusSubscriber(modid = OnekeyminerChainableVisual.MODID)
public class KeyBindings {

    public static final String KEY_CATEGORY = "key.category." + OnekeyminerChainableVisual.MODID;

    public static final KeyMapping.Category OKM_VISUAL_CATEGORY = KeyMapping.Category.register(Identifier.parse(KEY_CATEGORY));
    // 按键：显示交互高亮（默认Shift）
    public static final KeyMapping SHOW_INTERACTION_KEY = new KeyMapping(
            "key." + OnekeyminerChainableVisual.MODID + ".show_interaction",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_LEFT_SHIFT,
            OKM_VISUAL_CATEGORY
    );

    // 按键：打开配置屏幕（默认O）
    public static final KeyMapping OPEN_CONFIG_KEY = new KeyMapping(
            "key." + OnekeyminerChainableVisual.MODID + ".open_config",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_O,
            OKM_VISUAL_CATEGORY
    );

    @SubscribeEvent
    public static void registerKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(SHOW_INTERACTION_KEY);
        event.register(OPEN_CONFIG_KEY);
    }

    /**
     * 检查是否按住了显示交互高亮的按键
     *
     * @return true if the key is currently pressed
     */
    public static boolean isShowInteractionKeyPressed() {
        return SHOW_INTERACTION_KEY.isDown();
    }

    /**
     * 检查是否按下了打开配置屏幕的按键
     *
     * @return true if the key was just pressed
     */
    public static boolean wasOpenConfigKeyPressed() {
        return OPEN_CONFIG_KEY.consumeClick();
    }
}