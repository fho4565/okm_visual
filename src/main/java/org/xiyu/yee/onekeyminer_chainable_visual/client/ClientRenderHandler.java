package org.xiyu.yee.onekeyminer_chainable_visual.client;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.xiyu.yee.onekeyminer.api.ChainPositionStore;
import org.xiyu.yee.onekeyminer.config.CommonConfig;
import org.xiyu.yee.onekeyminer_chainable_visual.Config;

import java.util.*;

import static net.minecraft.client.renderer.rendertype.LayeringTransform.NO_LAYERING;
import static net.minecraft.client.renderer.rendertype.OutputTarget.ITEM_ENTITY_TARGET;

@EventBusSubscriber(modid = "onekeyminer_chainable_visual", value = Dist.CLIENT)
public class ClientRenderHandler {
    public static long REQUEST_THROTTLE_MS = 250L;
    private static RenderType LINES_TRANSPARENT;
    private static final RenderPipeline TRANSPARENT_LINES_PIPELINE;
    private static boolean PIPELINE_INIT_ATTEMPTED = false;
    // 十字准星追踪（原逻辑保留，但禁用网络请求防止与主模组冲突）
    private static BlockPos lastTargetPos = null;
    private static long lastRequestTime = 0L;
    private static HitResult.Type lastTargetType;

    static {
        TRANSPARENT_LINES_PIPELINE = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.MATRICES_FOG_SNIPPET)
                .withVertexShader("core/rendertype_lines")
                .withFragmentShader("core/rendertype_lines")
                .withBlend(BlendFunction.TRANSLUCENT)
                .withCull(false)
                .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                .withVertexFormat(DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.DEBUG_LINES)
                .withLocation("pipeline/transparent_lines")
                .build());

        LINES_TRANSPARENT = RenderType.create(
                "lines_transparent",
                RenderSetup.builder(TRANSPARENT_LINES_PIPELINE)
                        .setOutline(RenderSetup.OutlineProperty.NONE)
                        .setLayeringTransform(NO_LAYERING)
                        .setOutputTarget(ITEM_ENTITY_TARGET)
                        .createRenderSetup()
        );
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent.AfterTranslucentBlocks event) {
        Minecraft mc = Minecraft.getInstance();
        // 十字准星追踪（原逻辑保留）
        tryRequestRecomputeIfNeeded(mc);
        if (lastTargetPos != null) {
            PoseStack poseStack = event.getPoseStack();

            if (mc.player == null) {
                return;
            }

            Vec3 camPos = mc.gameRenderer.getMainCamera().position();

            // 平移矩阵（抵消相机位置，确保方块在世界中正确渲染）
            poseStack.pushPose();
            poseStack.translate(-camPos.x, -camPos.y, -camPos.z);

            String playerUuid = mc.player.getUUID().toString();
            MultiBufferSource.BufferSource bufferSource = mc.renderBuffers().bufferSource();
            boolean configShowThroughWalls = Config.isShowThroughWalls();
            // 渲染各类型方块（移除种植渲染）
            if (lastTargetType == HitResult.Type.BLOCK) {
                // 直接获取实时位置 - 无需任何缓存机制
                List<BlockPos> mining = ChainPositionStore.getMiningPositions(playerUuid);
                List<BlockPos> interact = ChainPositionStore.getInteractionPositions(playerUuid);
                // 读取配置和按键状态
                boolean configShowMining = Config.isShowMining();
                boolean configShowInteract = Config.isShowInteraction();
                boolean isInteractionKeyPressed = KeyBindings.isShowInteractionKeyPressed();
                boolean configOutlineMode = Config.isOutlineMode();
                // 根据按键状态决定显示模式：
                // 按住Shift时显示交互高亮，否则显示挖掘高亮
                boolean showMining = configShowMining && !isInteractionKeyPressed;
                boolean showInteract = configShowInteract && isInteractionKeyPressed;
                float[] miningColor = Config.getMiningColor();
                float[] interactColor = Config.getInteractionColor();
                if (showMining) {
                    renderBoxes(poseStack, bufferSource, mining, miningColor, configOutlineMode, configShowThroughWalls);
                }
                if (showInteract) {
                    renderBoxes(poseStack, bufferSource, interact, interactColor, configOutlineMode, configShowThroughWalls);
                }
            } else if (lastTargetType == HitResult.Type.ENTITY) {
                // 渲染羊高亮（替代mixin中的setGlowingTag）
                renderSheepHighlight(poseStack, bufferSource, mc, playerUuid, configShowThroughWalls);
            }

            poseStack.popPose();
            // 确保所有缓冲区刷新（如果某些类型在 renderBoxes 内没有 endBatch，会在这里强制结束）
            try {
                bufferSource.endBatch();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void renderBoxes(PoseStack poseStack,
                                    MultiBufferSource.BufferSource bufferSource,
                                    List<BlockPos> positions,
                                    float[] color,
                                    boolean outlineMode,
                                    boolean showThroughWalls) {
        if (positions == null || positions.isEmpty()) {
            return;
        }

        VoxelShape mergedShape = Shapes.empty();
        for (BlockPos blockPos : positions) {
            VoxelShape voxelShape = Shapes.create(new AABB(blockPos).inflate(0.002));
            mergedShape = Shapes.or(mergedShape, voxelShape);
        }
        if (mergedShape.isEmpty()) {
            return;
        }

        PoseStack.Pose pose = poseStack.last();

        RenderType selectedType = showThroughWalls ? LINES_TRANSPARENT : RenderTypes.LINES;

        VertexConsumer lineConsumer = bufferSource.getBuffer(selectedType);
        mergedShape.forAllEdges((x1, y1, z1, x2, y2, z2) -> {
            if (showThroughWalls) {
                final double dx = x2 - x1;
                final double dy = y2 - y1;
                final double dz = z2 - z1;
                final double magSq = dx * dx + dy * dy + dz * dz;
                if (magSq > 1e-8) {
                    final double invMag = 1.0 / Math.sqrt(magSq);
                    final float nx = (float) (dx * invMag);
                    final float ny = (float) (dy * invMag);
                    final float nz = (float) (dz * invMag);
                    addLineVertexWithNormal(lineConsumer, pose, x1, y1, z1, color, nx, ny, nz);
                    addLineVertexWithNormal(lineConsumer, pose, x2, y2, z2, color, nx, ny, nz);
                }
            } else {
                addLineVertex(lineConsumer, pose, x1, y1, z1, color);
                addLineVertex(lineConsumer, pose, x2, y2, z2, color);
            }
        });
        bufferSource.endBatch(selectedType);
        if (!showThroughWalls && outlineMode) {
            VertexConsumer contrastConsumer = bufferSource.getBuffer(LINES_TRANSPARENT);
            float[] contrastColor = new float[]{color[0], color[1], color[2], color[3] * 0.3f}; // 更透明的对比色
            mergedShape.forAllEdges((x1, y1, z1, x2, y2, z2) -> {
                addLineVertex(contrastConsumer, pose, x1, y1, z1, contrastColor);
                addLineVertex(contrastConsumer, pose, x2, y2, z2, contrastColor);
            });
            bufferSource.endBatch(LINES_TRANSPARENT);
        }
        if (outlineMode) {
            VertexConsumer outlineConsumer = bufferSource.getBuffer(RenderTypes.LINES);
            float outlineAlpha = color[3] * 0.6f;
            float[] outlineColor = new float[]{color[0], color[1], color[2], outlineAlpha};
            for (double offset : new double[]{-0.01, 0.01}) {
                VoxelShape outlineShape = Shapes.empty();
                for (AABB aabb : mergedShape.toAabbs()) {
                    AABB outlineAabb = aabb.inflate(offset);
                    outlineShape = Shapes.joinUnoptimized(outlineShape, Shapes.create(outlineAabb), BooleanOp.OR);
                }
                outlineShape.forAllEdges((x1, y1, z1, x2, y2, z2) -> {
                    addLineVertex(outlineConsumer, pose, x1, y1, z1, outlineColor);
                    addLineVertex(outlineConsumer, pose, x2, y2, z2, outlineColor);
                });
                bufferSource.endBatch(RenderTypes.LINES);
            }
        }
    }

    private static void addLineVertex(VertexConsumer vc, PoseStack.Pose pose,
                                      double x, double y, double z, float[] color) {
        vc.addVertex(pose, (float) x, (float) y, (float) z)
                .setColor(color[0], color[1], color[2], color[3])
                .setNormal(pose, 0f, 1f, 0f);
    }

    private static void addLineVertexWithNormal(VertexConsumer vc, PoseStack.Pose pose,
                                                double x, double y, double z, float[] color,
                                                float nx, float ny, float nz) {
        if (vc != null && pose != null && color != null && color.length >= 4) {
            vc.addVertex(pose, (float) x, (float) y, (float) z)
                    .setColor(color[0], color[1], color[2], color[3])
                    .setNormal(pose, nx, ny, nz);
        }
    }

    private static void tryRequestRecomputeIfNeeded(Minecraft mc) {
        if (mc == null || mc.player == null) {
            return;
        }
        String uuid = mc.player.getUUID().toString();

        // 仅当连锁模式激活时请求重新计算
        if (!ChainPositionStore.isChainModeActive(uuid)) {
            lastTargetPos = null;
            return;
        }

        // 获取当前准星指向的方块
        HitResult hitResult = mc.hitResult;
        BlockPos currentTarget;
        if (hitResult != null) {
            if (hitResult.getType() == HitResult.Type.BLOCK) {
                currentTarget = ((BlockHitResult) hitResult).getBlockPos();
                lastTargetType = HitResult.Type.BLOCK;
            } else if (hitResult.getType() == HitResult.Type.ENTITY) {
                currentTarget = ((EntityHitResult) hitResult).getEntity().blockPosition();
                lastTargetType = HitResult.Type.ENTITY;
            } else {
                lastTargetType = HitResult.Type.MISS;
                lastTargetPos = null;
                return;
            }
        } else {
            lastTargetPos = null;
            return;
        }

        // 目标变化且节流时间到，发送请求
        long now = System.currentTimeMillis();
        if (!Objects.equals(currentTarget, lastTargetPos) && now - lastRequestTime >= REQUEST_THROTTLE_MS) {
            lastRequestTime = now;
            lastTargetPos = currentTarget;
        }
    }

    /**
     * 渲染羊高亮（替代 mixin 中的 setGlowingTag）
     */
    private static void renderSheepHighlight(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource,
                                             Minecraft mc, String playerUuid, boolean showThroughWalls) {
        // 检查连锁模式是否开启
        if (!ChainPositionStore.isChainModeActive(playerUuid)) {
            return;
        }

        // 检查配置是否启用剪羊毛高亮
        if (!Config.isShearingEnabled()) {
            return;
        }

        // 检查玩家是否手持剪刀
        ItemStack mainHand = mc.player.getMainHandItem();
        ItemStack offHand = mc.player.getOffhandItem();
        if (!mainHand.is(Items.SHEARS) && !offHand.is(Items.SHEARS)) {
            return;
        }

        // 检查玩家是否正在瞄准羊
        HitResult hitResult = mc.hitResult;
        if (hitResult == null || hitResult.getType() != HitResult.Type.ENTITY) {
            return;
        }
        if (((EntityHitResult) hitResult).getEntity() instanceof Sheep sheep) {
            double searchRadius = (double) CommonConfig.INSTANCE.maxChainDepth.get() / 2;
            if (CommonConfig.INSTANCE.enableDiagonalChaining.get()) {
                searchRadius *= 1.5F;
            }
            AABB searchBox = new AABB(sheep.getX() - searchRadius,
                    sheep.getY() - searchRadius,
                    sheep.getZ() - searchRadius,
                    sheep.getX() + searchRadius
                    , sheep.getY() + searchRadius,
                    sheep.getZ() + searchRadius
            );
            double range = Config.getShearingRange();
            List<Sheep> list = mc.level.getEntitiesOfClass(Sheep.class, mc.player.getBoundingBox().inflate(range));
            Set<AABB> sheepBoxes = mc.level.getEntitiesOfClass(Sheep.class, searchBox).stream()
                    .collect(HashSet::new, (uuids, sheepX) -> {
                        if (list.contains(sheepX) && sheepX.isAlive() && sheepX.readyForShearing()) {
                            uuids.add(sheepX.getBoundingBox().inflate(0.1));
                            list.remove(sheepX);
                        }
                    }, Set::addAll);

            float[] shearingColor = Config.getShearingColor();
            renderSheepOutlines(poseStack, bufferSource, sheepBoxes, shearingColor, showThroughWalls);
        }
    }

    /**
     * 渲染羊轮廓
     */
    private static void renderSheepOutlines(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource,
                                            Set<AABB> sheepBoxes, float[] color, boolean showThroughWalls) {

        PoseStack.Pose pose = poseStack.last();

        RenderType selectedType = showThroughWalls ? LINES_TRANSPARENT : RenderTypes.LINES;

        VertexConsumer lineConsumer = bufferSource.getBuffer(selectedType);

        // 为每只羊渲染边界框轮廓
        for (AABB box : sheepBoxes) {
            // 渲染边界框的12条边
            renderAABBOutline(lineConsumer, pose, box, color);
        }

        // 结束批次
        bufferSource.endBatch(selectedType);
    }

    /**
     * 渲染 AABB 的轮廓线
     */
    private static void renderAABBOutline(VertexConsumer consumer, PoseStack.Pose pose, AABB box, float[] color) {
        // 获取边界框的8个顶点
        float minX = (float) box.minX;
        float minY = (float) box.minY;
        float minZ = (float) box.minZ;
        float maxX = (float) box.maxX;
        float maxY = (float) box.maxY;
        float maxZ = (float) box.maxZ;

        // 底面的4条边
        addLine(consumer, pose, minX, minY, minZ, maxX, minY, minZ, color); // 前边
        addLine(consumer, pose, maxX, minY, minZ, maxX, minY, maxZ, color); // 右边
        addLine(consumer, pose, maxX, minY, maxZ, minX, minY, maxZ, color); // 后边
        addLine(consumer, pose, minX, minY, maxZ, minX, minY, minZ, color); // 左边

        // 顶面的4条边
        addLine(consumer, pose, minX, maxY, minZ, maxX, maxY, minZ, color); // 前边
        addLine(consumer, pose, maxX, maxY, minZ, maxX, maxY, maxZ, color); // 右边
        addLine(consumer, pose, maxX, maxY, maxZ, minX, maxY, maxZ, color); // 后边
        addLine(consumer, pose, minX, maxY, maxZ, minX, maxY, minZ, color); // 左边

        // 垂直的4条边
        addLine(consumer, pose, minX, minY, minZ, minX, maxY, minZ, color); // 前左
        addLine(consumer, pose, maxX, minY, minZ, maxX, maxY, minZ, color); // 前右
        addLine(consumer, pose, maxX, minY, maxZ, maxX, maxY, maxZ, color); // 后右
        addLine(consumer, pose, minX, minY, maxZ, minX, maxY, maxZ, color); // 后左
    }

    /**
     * 添加一条线段
     */
    private static void addLine(VertexConsumer consumer, PoseStack.Pose pose,
                                float x1, float y1, float z1, float x2, float y2, float z2, float[] color) {
        consumer.addVertex(pose, x1, y1, z1)
                .setColor(color[0], color[1], color[2], color[3])
                .setNormal(pose, 0f, 1f, 0f);
        consumer.addVertex(pose, x2, y2, z2)
                .setColor(color[0], color[1], color[2], color[3])
                .setNormal(pose, 0f, 1f, 0f);
    }
}
