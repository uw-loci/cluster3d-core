import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.image.ImageView;
import javafx.stage.Stage;

import qupath.ext.cluster3d.model.CellRef;
import qupath.ext.cluster3d.model.PointCloudData;
import qupath.ext.cluster3d.service.CellCropService;
import qupath.ext.cluster3d.ui.Cluster3DNavigatorPane;
import qupath.lib.gui.QuPathGUI;
import qupath.lib.images.ImageData;
import qupath.lib.images.servers.WrappedBufferedImageServer;
import qupath.lib.objects.PathDetectionObject;
import qupath.lib.objects.classes.PathClass;
import qupath.lib.roi.ROIs;
import qupath.lib.roi.interfaces.ROI;

/**
 * Real-QuPath scenario for two late results in the 3D navigator pane.
 *
 * <p>Part A, reload: the pane reads image "slow" (each detection's measurements take a
 * moment), and while that read runs the viewer switches to image "fast". The pane must end
 * showing "fast" (3 points), not the 5 points of "slow" arriving late.
 *
 * <p>Part B, preview: a cell crop that takes a moment is asked for, and the cloud is cleared
 * before it arrives. The late crop must not be shown and must not throw on the JavaFX thread.
 *
 * <p>Run with the standalone navigator's jar, which shades this library:
 * qp-gui harness/Cluster3dStaleResultScenario.java ../qupath-extension-cluster-3d-navigator
 */
public final class Cluster3dStaleResultScenario {

    private static int failures = 0;

    private static volatile long measurementDelayMs = 0;

    private static final List<Throwable> FX_ERRORS = Collections.synchronizedList(new ArrayList<>());

    private static void check(boolean condition, String what) {
        System.out.println((condition ? "[PASS] " : "[FAIL] ") + what);
        if (!condition) failures++;
    }

    /** A detection whose measurements take a moment to read while the delay is set. */
    private static final class SlowDetection extends PathDetectionObject {
        private final boolean slow;

        SlowDetection(ROI roi, PathClass pathClass, boolean slow) {
            super(roi, pathClass);
            this.slow = slow;
        }

        @Override
        public Map<String, Number> getMeasurements() {
            long delay = measurementDelayMs;
            if (slow && delay > 0 && !Platform.isFxApplicationThread()) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return super.getMeasurements();
        }
    }

    private static ImageData<BufferedImage> image(String name, int cells, boolean slow) {
        var server = new WrappedBufferedImageServer(name, new BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB));
        ImageData<BufferedImage> data = new ImageData<>(server, ImageData.ImageType.FLUORESCENCE);
        for (int i = 0; i < cells; i++) {
            var det = new SlowDetection(ROIs.createRectangleROI(20 + 30 * i, 40, 12, 12, null),
                    PathClass.fromString("Cluster " + (i % 2)), slow);
            det.getMeasurementList().put("UMAP1", i);
            det.getMeasurementList().put("UMAP2", i * 2.0);
            det.getMeasurementList().put("UMAP3", i * 3.0);
            data.getHierarchy().addObject(det);
        }
        return data;
    }

    public static void main(String[] args) throws Exception {
        startFx();
        QuPathGUI qupath = onFx(QuPathGUI::createHiddenInstance);
        onFx(() -> {
            Thread.currentThread().setUncaughtExceptionHandler((t, e) -> FX_ERRORS.add(e));
            return null;
        });

        ImageData<BufferedImage> slowImage = image("slow", 5, true);
        ImageData<BufferedImage> fastImage = image("fast", 3, false);

        // ---- Part A: a slow read overtaken by an image switch ----
        onFx(() -> {
            qupath.getViewer().setImageData(fastImage);
            return null;
        });
        Cluster3DNavigatorPane pane = onFx(() -> {
            var p = new Cluster3DNavigatorPane(qupath);
            var stage = new Stage();
            stage.setScene(new Scene(p, 900, 600));
            stage.show();
            p.initialLoad();
            return p;
        });
        check(waitFor(() -> points(pane) == 3), "the pane shows image \"fast\" (3 points)");

        measurementDelayMs = 400;
        onFx(() -> {
            qupath.getViewer().setImageData(slowImage);
            return null;
        });
        Thread.sleep(500);
        onFx(() -> {
            qupath.getViewer().setImageData(fastImage);
            return null;
        });
        // The slow read needs 5 x 400 ms or more; wait well past it.
        Thread.sleep(6000);
        measurementDelayMs = 0;
        int shown = onFx(() -> points(pane));
        check(shown == 3, "after switching slow -> fast during the slow read, the pane shows \"fast\" (3 points), got "
                + shown);

        // ---- Part B: a crop that arrives after the cloud was cleared ----
        onFx(() -> {
            pane.reload();
            return null;
        });
        check(waitFor(() -> points(pane) == 3), "the pane is showing 3 points again before the preview test");
        Field cropField = Cluster3DNavigatorPane.class.getDeclaredField("cropService");
        cropField.setAccessible(true);
        onFx(() -> {
            cropField.set(pane, new CellCropService(qupath) {
                @Override
                public BufferedImage readCrop(CellRef ref, double cropScale, List<String> channelNames) {
                    try {
                        Thread.sleep(800);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB);
                }
            });
            return null;
        });
        FX_ERRORS.clear();
        onFx(() -> {
            Method load = Cluster3DNavigatorPane.class.getDeclaredMethod("loadPreview", int.class);
            load.setAccessible(true);
            load.invoke(pane, 0);
            Method clear = Cluster3DNavigatorPane.class.getDeclaredMethod("clearCloud", String.class);
            clear.setAccessible(true);
            clear.invoke(pane, "cleared by the scenario");
            return null;
        });
        Thread.sleep(2000);
        ImageView preview = (ImageView) field(pane, "previewView");
        Label caption = (Label) field(pane, "previewCaption");
        check(onFx(() -> preview.getImage() == null),
                "a crop that arrives after the cloud was cleared is not shown (caption: \""
                        + onFx(caption::getText) + "\")");
        check(FX_ERRORS.isEmpty(), "the late crop does not throw on the JavaFX thread"
                + (FX_ERRORS.isEmpty() ? "" : ": " + FX_ERRORS.get(0)));

        onFx(() -> {
            pane.dispose();
            pane.getScene().getWindow().hide();
            qupath.getViewer().setImageData(null);
            return null;
        });
        System.out.println();
        System.out.println(failures == 0 ? "SCENARIO PASSED" : "SCENARIO FAILED (" + failures + ")");
        Platform.exit();
        System.exit(failures == 0 ? 0 : 1);
    }

    private static int points(Cluster3DNavigatorPane pane) throws Exception {
        PointCloudData data = (PointCloudData) field(pane, "data");
        return data == null ? 0 : data.refs.length;
    }

    private static Object field(Object target, String name) throws Exception {
        Field f = Cluster3DNavigatorPane.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static boolean waitFor(Callable<Boolean> condition) throws Exception {
        long end = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < end) {
            if (onFx(condition)) return true;
            Thread.sleep(200);
        }
        return false;
    }

    private static void startFx() throws Exception {
        CountDownLatch up = new CountDownLatch(1);
        try {
            Platform.startup(up::countDown);
        } catch (IllegalStateException alreadyRunning) {
            up.countDown();
        }
        if (!up.await(60, TimeUnit.SECONDS)) {
            throw new IllegalStateException("JavaFX did not start");
        }
        Platform.setImplicitExit(false);
    }

    private static <T> T onFx(Callable<T> work) throws Exception {
        FutureTask<T> task = new FutureTask<>(work);
        Platform.runLater(task);
        return task.get(180, TimeUnit.SECONDS);
    }
}
