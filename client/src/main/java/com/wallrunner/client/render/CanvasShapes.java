package com.wallrunner.client.render;

import javafx.scene.canvas.GraphicsContext;

/** 心形、星形路径绘制共享工具（非独立业务组件，避免小函数类膨胀）。 */
final class CanvasShapes {
    private CanvasShapes() {}

static void drawStar(GraphicsContext gc, double cx, double cy, double outerR, double innerR, int points) {
        double[] xPoints = new double[points * 2];
        double[] yPoints = new double[points * 2];
        for (int i = 0; i < points * 2; i++) {
            double angle = Math.PI / 2 + i * Math.PI / points;
            double r = (i % 2 == 0) ? outerR : innerR;
            xPoints[i] = cx + r * Math.cos(angle);
            yPoints[i] = cy - r * Math.sin(angle);
        }
        gc.fillPolygon(xPoints, yPoints, points * 2);
    }

static void drawStarStroke(GraphicsContext gc, double cx, double cy, double outerR, double innerR, int points) {
        double[] xPoints = new double[points * 2];
        double[] yPoints = new double[points * 2];
        for (int i = 0; i < points * 2; i++) {
            double angle = Math.PI / 2 + i * Math.PI / points;
            double r = (i % 2 == 0) ? outerR : innerR;
            xPoints[i] = cx + r * Math.cos(angle);
            yPoints[i] = cy - r * Math.sin(angle);
        }
        gc.strokePolygon(xPoints, yPoints, points * 2);
    }

static void drawHeart(GraphicsContext gc, double x, double y, double size) {
        double s = size / 2;
        gc.beginPath();
        gc.moveTo(x + s / 2, y + s * 0.2);
        gc.bezierCurveTo(x + s / 2, y, x, y, x, y + s * 0.3);
        gc.bezierCurveTo(x, y + s * 0.6, x + s / 2, y + s * 0.8, x + s / 2, y + s);
        gc.bezierCurveTo(x + s / 2, y + s * 0.8, x + s, y + s * 0.6, x + s, y + s * 0.3);
        gc.bezierCurveTo(x + s, y, x + s / 2, y, x + s / 2, y + s * 0.2);
        gc.closePath();
        gc.fill();
    }
}
