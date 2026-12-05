package com.skinoverlay;

import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Layers every PNG in  .minecraft/skin_overlays/  on top of the local player's skin.
 * Each PNG must use the normal 64x64 skin layout (same as a Minecraft skin file),
 * with transparent pixels wherever you do not want to paint anything.
 *
 * The texture-manager / skin-id handling uses a little reflection on purpose, so it keeps
 * working even though Mojang renamed these classes between versions.
 */
public final class SkinOverlay {
    private static final Logger LOG = LoggerFactory.getLogger("skin_overlay");
    private static final Pattern ID_LIKE = Pattern.compile("^[a-z0-9_.-]+:[a-z0-9/._-]+$");

    private static Path dir;
    private static int counter;

    private static Object ourTexture;     // the texture we registered
    private static Object lastId;         // skin texture id we replaced
    private static String lastSig = "";   // which overlay files/timestamps we applied
    private static NativeImage base;      // untouched copy of the real skin

    private static Method getTexM, registerM;
    private static boolean warnedNoSkin, failedOnce;

    private SkinOverlay() {}

    public static void init() {
        try {
            dir = FabricLoader.getInstance().getGameDir().resolve("skin_overlays");
            Files.createDirectories(dir);
            LOG.info("Skin Overlay ready. Put your PNG files in: {}", dir.toAbsolutePath());
        } catch (Exception e) {
            LOG.error("Could not create skin_overlays folder", e);
        }
    }

    public static void tick(Minecraft mc) {
        if (dir == null || mc.player == null) return;
        if (++counter % 10 != 0) return; // twice a second is plenty
        try {
            update(mc);
        } catch (Throwable t) {
            if (!failedOnce) {
                failedOnce = true;
                LOG.error("Skin Overlay failed (will keep quiet after this)", t);
            }
        }
    }

    // ------------------------------------------------------------------

    private static void update(Minecraft mc) throws Exception {
        Object skin = mc.player.getSkin();
        Object tm = mc.getTextureManager();

        Object id = pickSkinId(skin, tm);
        if (id == null) {
            if (!warnedNoSkin) {
                warnedNoSkin = true;
                LOG.info("Waiting for your downloaded skin (default Steve/Alex skins are not supported).");
            }
            return;
        }
        warnedNoSkin = false;

        Object current = getTex(tm, id);
        List<Path> files = listPngs();
        String sig = signature(files);
        boolean ours = ourTexture != null && current == ourTexture;

        if (ours && id.equals(lastId) && sig.equals(lastSig)) return; // nothing changed

        if (!ours) {
            // A fresh, vanilla skin texture is loaded. Remember it before touching it.
            if (files.isEmpty()) return;
            if (!(current instanceof DynamicTexture dt) || dt.getPixels() == null) return;
            NativeImage src = dt.getPixels();
            NativeImage copy = new NativeImage(src.getWidth(), src.getHeight(), false);
            for (int y = 0; y < src.getHeight(); y++)
                for (int x = 0; x < src.getWidth(); x++)
                    copy.setPixel(x, y, src.getPixel(x, y));
            if (base != null) base.close();
            base = copy;
        }
        if (base == null) return;

        List<NativeImage> overlays = new ArrayList<>();
        NativeImage out;
        try {
            for (Path p : files) {
                try (InputStream in = Files.newInputStream(p)) {
                    NativeImage img = NativeImage.read(in);
                    if (img.getWidth() != 64 || img.getHeight() != 64) {
                        LOG.warn("{} is {}x{}; overlays must be 64x64 (skin layout). Skipping.",
                                p.getFileName(), img.getWidth(), img.getHeight());
                        img.close();
                    } else {
                        overlays.add(img);
                    }
                } catch (Exception e) {
                    LOG.warn("Could not read {}: {}", p.getFileName(), e.toString());
                }
            }
            out = compose(base, overlays);
        } finally {
            for (NativeImage i : overlays) i.close();
        }

        DynamicTexture tex = newTexture(out);
        registerM.invoke(tm, id, tex);   // replaces (and frees) the old texture under the same id
        ourTexture = tex;
        lastId = id;
        lastSig = sig;
        LOG.info("Applied {} overlay file(s) to your skin.", overlays.size());
    }

    // ------------------------------------------------------------------ image work

    private static NativeImage compose(NativeImage b, List<NativeImage> overlays) {
        int w = b.getWidth(), h = b.getHeight();
        NativeImage out = new NativeImage(w, h, false);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                out.setPixel(x, y, b.getPixel(x, y));

        for (NativeImage ov : overlays) {
            int ow = Math.min(w, ov.getWidth()), oh = Math.min(h, ov.getHeight());
            for (int y = 0; y < oh; y++) {
                for (int x = 0; x < ow; x++) {
                    int s = ov.getPixel(x, y);
                    int sa = (s >>> 24) & 0xFF;
                    if (sa == 0) continue;
                    if (sa == 255) { out.setPixel(x, y, s); continue; }
                    int d = out.getPixel(x, y);
                    int da = (d >>> 24) & 0xFF;
                    int oa = sa + da * (255 - sa) / 255;
                    if (oa == 0) continue;
                    int res = oa << 24;
                    for (int shift = 0; shift <= 16; shift += 8) {
                        int sc = (s >>> shift) & 0xFF;
                        int dc = (d >>> shift) & 0xFF;
                        int c = (sc * sa + dc * da * (255 - sa) / 255) / oa;
                        res |= (Math.min(255, c) << shift);
                    }
                    out.setPixel(x, y, res);
                }
            }
        }
        return out;
    }

    private static DynamicTexture newTexture(NativeImage img) throws Exception {
        for (Constructor<?> c : DynamicTexture.class.getConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length == 1 && p[0] == NativeImage.class) {
                return (DynamicTexture) c.newInstance(img);
            }
            if (p.length == 2 && p[0] == Supplier.class && p[1] == NativeImage.class) {
                Supplier<String> label = () -> "skin_overlay";
                return (DynamicTexture) c.newInstance(label, img);
            }
        }
        throw new IllegalStateException("No usable DynamicTexture constructor found");
    }

    // ------------------------------------------------------------------ files

    private static List<Path> listPngs() throws Exception {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".png"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase()))
                    .forEach(out::add);
        }
        return out;
    }

    private static String signature(List<Path> files) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (Path p : files) {
            sb.append(p.getFileName()).append('|')
              .append(Files.getLastModifiedTime(p).toMillis()).append('|')
              .append(Files.size(p)).append(';');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ skin id + texture manager (reflection)

    /** Finds the id of the local player's downloaded skin texture, or null if not available. */
    private static Object pickSkinId(Object skin, Object tm) throws Exception {
        RecordComponent[] rc = skin.getClass().getRecordComponents();
        if (rc == null || rc.length == 0) return null;
        rc[0].getAccessor().setAccessible(true);
        Object body = rc[0].getAccessor().invoke(skin); // the body texture is the first field

        List<Object> candidates = new ArrayList<>();
        collectIds(body, 0, candidates);
        if (candidates.isEmpty()) return null;

        resolveMethods(tm, candidates.get(0));
        for (Object cand : candidates) {
            Object t = getTex(tm, cand);
            if (t == ourTexture && t != null) return cand;
            if (t instanceof DynamicTexture) return cand;
        }
        return null;
    }

    private static void collectIds(Object o, int depth, List<Object> out) throws Exception {
        if (o == null || depth > 3) return;
        if (o instanceof String || o instanceof Number || o instanceof Boolean) return;
        String s = String.valueOf(o);
        if (!s.startsWith("http") && ID_LIKE.matcher(s).matches()) {
            out.add(o);
            return;
        }
        RecordComponent[] rc = o.getClass().getRecordComponents();
        if (rc == null) return;
        for (RecordComponent c : rc) {
            Method acc = c.getAccessor();
            acc.setAccessible(true);
            collectIds(acc.invoke(o), depth + 1, out);
        }
    }

    private static void resolveMethods(Object tm, Object sampleId) {
        if (getTexM != null && registerM != null) return;
        for (Method m : tm.getClass().getMethods()) {
            if (Modifier.isStatic(m.getModifiers())) continue;
            Class<?>[] p = m.getParameterTypes();
            if (getTexM == null && p.length == 1 && p[0].isInstance(sampleId)
                    && m.getReturnType() != void.class
                    && m.getReturnType().isAssignableFrom(DynamicTexture.class)) {
                getTexM = m;
            }
            if (registerM == null && p.length == 2 && p[0].isInstance(sampleId)
                    && p[1].isAssignableFrom(DynamicTexture.class)
                    && m.getReturnType() == void.class) {
                registerM = m;
            }
        }
        if (getTexM == null || registerM == null) {
            throw new IllegalStateException("Could not find texture manager methods");
        }
    }

    private static Object getTex(Object tm, Object id) throws Exception {
        return getTexM.invoke(tm, id);
    }
}
