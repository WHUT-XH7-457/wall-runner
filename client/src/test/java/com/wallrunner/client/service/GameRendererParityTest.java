package com.wallrunner.client.service;

import com.wallrunner.client.render.*;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Obstacle;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.snapshot.GameSnapshot;
import javafx.application.Platform;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.scene.text.TextAlignment;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class GameRendererParityTest {

    @BeforeAll
    static void initToolkit() {
        try {
            Platform.startup(() -> {});
        } catch (IllegalStateException alreadyRunning) {
            // 其他 JavaFX 测试已初始化 Toolkit
        }
        Platform.setImplicitExit(false);
    }

    @Test
    void newSplitRendererMatchesBaselinePixelsForMenuAndPlaying() throws Exception {
        runOnFx(() -> {
            assertParity(false, "renderer-baseline/playing.png");
            assertParity(true, "renderer-baseline/menu.png");
            return null;
        });
    }

    @Test
    void graphicsContextStateIsRestoredAfterEveryRender() throws Exception {
        runOnFx(() -> {
            Canvas canvas = new Canvas(400, 600);
            GraphicsContext gc = canvas.getGraphicsContext2D();
            GameRenderer renderer = new GameRenderer();
            renderer.bindCanvas(canvas);
            gc.setGlobalAlpha(0.37);
            gc.setTextAlign(TextAlignment.RIGHT);
            gc.setLineWidth(3.75);

            renderer.render(GameSnapshot.from(scene(false), 12), "relay_host", -200, true, "p1");
            assertEquals(0.37, gc.getGlobalAlpha(), 1e-6);
            assertEquals(TextAlignment.RIGHT, gc.getTextAlign());
            assertEquals(3.75, gc.getLineWidth(), 1e-6);

            renderer.spawnJumpParticles(60, -150, "left", 30, 30);
            renderer.render(GameSnapshot.from(scene(true), 13), "single", -180, false, "p2");
            assertEquals(0.37, gc.getGlobalAlpha(), 1e-6);
            assertEquals(TextAlignment.RIGHT, gc.getTextAlign());
            renderer.clearEffects();
            return null;
        });
    }

    private void assertParity(boolean menu, String resource) throws Exception {
        Canvas canvas = new Canvas(400, 600);
        GameRenderer renderer = new GameRenderer();
        renderer.bindCanvas(canvas);
        renderer.render(GameSnapshot.from(scene(menu), 1), "relay_host", -200, true, "p1");
        WritableImage wi = new WritableImage(400, 600);
        canvas.snapshot(null, wi);
        PixelReader pr = wi.getPixelReader();

        BufferedImage expected = ImageIO.read(getClass().getClassLoader().getResourceAsStream(resource));
        assertNotNull(expected);
        int mismatches = 0;
        for (int y = 0; y < 600; y++) {
            for (int x = 0; x < 400; x++) {
                if (pr.getArgb(x, y) != expected.getRGB(x, y)) mismatches++;
            }
        }
        assertEquals(0, mismatches, resource + " 必须与基线 Renderer 像素完全一致");
    }

    private static GameState scene(boolean menu) {
        GameState s = new GameState();
        s.setPhase(menu ? "menu" : "playing");
        s.setCameraY(-200);
        s.setCameraTargetY(-200);
        addPlayer(s, "p1", "玩家一", 60, -150, "left", "#4ecca3", "#3db892", 120, 2, false, false);
        addPlayer(s, "p2", "玩家二", 280, -170, "right", "#3498db", "#2980b9", 80, 3, true, false);
        addPlayer(s, "p3", "上方玩家", 120, -950, "left", "#f1c40f", "#d4ac0d", 210, 1, false, false);
        addPlayer(s, "p4", "下方玩家", 200, 650, "right", "#9b59b6", "#8e44ad", 40, 3, false, true);

        Obstacle spikeL = new Obstacle();
        spikeL.setX(60); spikeL.setY(-90); spikeL.setWidth(30); spikeL.setHeight(50); spikeL.setType("wall_spike"); spikeL.setSide("left");
        Obstacle spikeR = new Obstacle();
        spikeR.setX(310); spikeR.setY(-40); spikeR.setWidth(30); spikeR.setHeight(50); spikeR.setType("wall_spike"); spikeR.setSide("right");
        Obstacle plat = new Obstacle();
        plat.setX(145); plat.setY(-25); plat.setWidth(85); plat.setHeight(40); plat.setType("floating");
        s.getObstacles().add(spikeL);
        s.getObstacles().add(spikeR);
        s.getObstacles().add(plat);
        return s;
    }

    private static void addPlayer(GameState s, String id, String name, double x, double y, String side,
                                  String fill, String stroke, int score, int lives, boolean jumping, boolean kb) {
        Player p = new Player(id, name);
        p.setX(x); p.setY(y); p.setSide(side); p.setFillColor(fill); p.setStrokeColor(stroke); p.setStrokeWidth(0.8);
        p.setScore(score); p.setLives(lives); p.setHighScore(200); p.setJumping(jumping);
        p.setKnockedBack(kb); p.setRotationAngle(kb ? 23.5 : 0); p.setCameraY(-200);
        s.getPlayers().put(id, p);
    }

    private static <T> T runOnFx(java.util.concurrent.Callable<T> work) throws Exception {
        FutureTask<T> task = new FutureTask<>(work);
        Platform.runLater(task);
        return task.get(15, TimeUnit.SECONDS);
    }
}
