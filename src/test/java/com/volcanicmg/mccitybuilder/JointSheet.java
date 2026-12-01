package com.volcanicmg.mccitybuilder;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * Before / after contact sheet of {@link WallJoints} pictures (dev): {@code java JointSheet <before dir> <after dir> <out.png> <name regex>}
 * puts every picture of the after dir matching the regex next to the same-named one of the before dir, only when they differ,
 * scaled to fit a few per row. {@code ./gradlew jointSheet -Pdirs=before,after,out.png -Ponly=regex}.
 */
public final class JointSheet {
    private JointSheet() {
    }

    public static void main(String[] a) throws Exception {
        File before = new File(a[0]), after = new File(a[1]);
        List<String> names = new ArrayList<>();
        File[] fs = after.listFiles((d, n) -> n.endsWith(".png") && n.matches(a[3]));
        java.util.Arrays.sort(fs);
        for (File f : fs) {
            File b = new File(before, f.getName());
            if (b.isFile() && !same(ImageIO.read(b), ImageIO.read(f))) names.add(f.getName());
        }
        int max = a.length > 4 ? Integer.parseInt(a[4]) : 6;
        if (names.size() > max) names = names.subList(0, max);
        if (names.isEmpty()) {
            System.out.println("no differing pictures");
            return;
        }
        int cols = Math.min(3, names.size()), rows = (names.size() + cols - 1) / cols;
        double scale = 0.55;
        BufferedImage first = ImageIO.read(new File(after, names.get(0)));
        int w = (int) (first.getWidth() * scale), h = (int) (first.getHeight() * scale), gap = 12, head = 22;
        BufferedImage out = new BufferedImage(cols * (2 * w + gap * 2) + gap, rows * (h + head + gap), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setColor(new Color(20, 20, 20));
        g.fillRect(0, 0, out.getWidth(), out.getHeight());
        for (int i = 0; i < names.size(); i++) {
            int x = gap + (i % cols) * (2 * w + gap * 2), y = (i / cols) * (h + head + gap) + head;
            g.setColor(Color.WHITE);
            g.drawString("BEFORE | AFTER  " + names.get(i).replace(".png", ""), x, y - 6);
            g.drawImage(ImageIO.read(new File(before, names.get(i))), x, y, w, h, null);
            g.drawImage(ImageIO.read(new File(after, names.get(i))), x + w + 4, y, w, h, null);
        }
        ImageIO.write(out, "png", new File(a[2]));
        System.out.println("wrote " + a[2] + " with " + names.size() + " pairs");
    }

    private static boolean same(BufferedImage x, BufferedImage y) {
        if (x.getWidth() != y.getWidth() || x.getHeight() != y.getHeight()) return false;
        for (int j = 0; j < x.getHeight(); j++) for (int i = 0; i < x.getWidth(); i++) if (x.getRGB(i, j) != y.getRGB(i, j)) return false;
        return true;
    }
}
