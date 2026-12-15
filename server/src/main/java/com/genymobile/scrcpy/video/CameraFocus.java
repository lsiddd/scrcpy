package com.genymobile.scrcpy.video;

import com.genymobile.scrcpy.AndroidVersions;
import com.genymobile.scrcpy.control.PositionMapper;
import com.genymobile.scrcpy.model.Point;
import com.genymobile.scrcpy.model.Position;
import com.genymobile.scrcpy.model.Size;
import com.genymobile.scrcpy.util.Ln;

import android.annotation.TargetApi;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.params.MeteringRectangle;

import java.util.Arrays;

@TargetApi(AndroidVersions.API_31_ANDROID_12)
final class CameraFocus {
    private final CaptureRequest.Builder builder;
    private final CaptureRequest defaults;
    private final PositionMapper mapper;
    private final Size captureSize;
    private final Rect sensor;
    private final boolean pointSupported;
    private final float maxDistance;
    private Float distance;

    CameraFocus(CameraCharacteristics characteristics, CaptureRequest.Builder builder, PositionMapper mapper, Size captureSize) {
        this.builder = builder;
        this.defaults = builder.build();
        this.mapper = mapper;
        this.captureSize = captureSize;

        Integer correction = defaults.get(CaptureRequest.DISTORTION_CORRECTION_MODE);
        Rect active = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        Rect raw = characteristics.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE);
        sensor = correction != null && correction == CaptureRequest.DISTORTION_CORRECTION_MODE_OFF && raw != null ? raw : active;

        Integer regions = characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF);
        int[] modes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        pointSupported = sensor != null && regions != null && regions > 0 && modes != null
                && Arrays.stream(modes).anyMatch(mode -> mode == CaptureRequest.CONTROL_AF_MODE_AUTO);

        int[] capabilities = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
        Float minimum = characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        boolean writable = characteristics.getAvailableCaptureRequestKeys().contains(CaptureRequest.LENS_FOCUS_DISTANCE);
        maxDistance = getMaxDistance(modes, capabilities, writable, minimum);
    }

    static float getMaxDistance(int[] modes, int[] capabilities, boolean writable, Float minimum) {
        if (!writable || minimum == null || !Float.isFinite(minimum) || minimum <= 0 || modes == null || capabilities == null) {
            return 0;
        }
        boolean supportsOff = Arrays.stream(modes).anyMatch(mode -> mode == CaptureRequest.CONTROL_AF_MODE_OFF);
        boolean manual = Arrays.stream(capabilities).anyMatch(cap -> cap == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR);
        return supportsOff && manual ? minimum : 0;
    }

    // A rotation or a reflection can map the first pixel to the far edge.
    private static boolean contains(Size size, Point point) {
        return point != null && point.getX() >= 0 && point.getX() <= size.getWidth() && point.getY() >= 0 && point.getY() <= size.getHeight();
    }

    static Point mapPosition(PositionMapper mapper, Position position, Size stream, Size array) {
        // A point outside a cropped video may otherwise map inside the sensor.
        if (!contains(position.getScreenSize(), position.getPoint())) {
            return null;
        }
        return toSensor(mapper.map(position), stream, array);
    }

    // Camera2 metering coordinates already include CONTROL_ZOOM_RATIO. Only the
    // center crop from the sensor aspect ratio to the stream remains.
    static Point toSensor(Point point, Size stream, Size array) {
        int w = stream.getWidth();
        int h = stream.getHeight();
        if (!contains(stream, point)) {
            return null;
        }
        double scale = Math.min((double) array.getWidth() / w, (double) array.getHeight() / h);
        int x = (int) Math.round((array.getWidth() - w * scale) / 2 + point.getX() * scale);
        int y = (int) Math.round((array.getHeight() - h * scale) / 2 + point.getY() * scale);
        return new Point(Math.min(x, array.getWidth() - 1), Math.min(y, array.getHeight() - 1));
    }

    boolean focusAt(Position position) {
        if (!pointSupported) {
            Ln.w("This camera does not support focus regions");
            return false;
        }
        Point center = mapPosition(mapper, position, captureSize, new Size(sensor.width(), sensor.height()));
        if (center == null) {
            return false;
        }

        int side = Math.max(1, Math.min(sensor.width(), sensor.height()) / 12);
        int x = Math.max(0, Math.min(center.getX() - side / 2, sensor.width() - side));
        int y = Math.max(0, Math.min(center.getY() - side / 2, sensor.height() - side));
        MeteringRectangle region = new MeteringRectangle(x, y, side, side, MeteringRectangle.METERING_WEIGHT_MAX);
        if (maxDistance > 0) {
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, defaults.get(CaptureRequest.LENS_FOCUS_DISTANCE));
        }
        builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO);
        builder.set(CaptureRequest.CONTROL_AF_REGIONS, new MeteringRectangle[]{region});
        Ln.i("Focus at " + center);
        return true;
    }

    void onCaptureCompleted(CaptureResult result) {
        if (maxDistance > 0) {
            Float current = result.get(CaptureResult.LENS_FOCUS_DISTANCE);
            distance = current != null && current >= 0 && current <= maxDistance ? current : null;
        }
    }

    void onFocusApplied(Float manualDistance) {
        // Advance only after submission. When returning to AF, wait for a fresh measurement.
        distance = manualDistance;
    }

    static Float step(Float value, float limit, boolean nearer) {
        if (value == null) {
            return null;
        }
        float delta = limit / 50;
        return Math.max(0, Math.min(limit, value + (nearer ? delta : -delta)));
    }

    boolean move(boolean nearer) {
        if (maxDistance <= 0) {
            Ln.w("This camera does not support manual focus");
            return false;
        }
        Float target = step(distance, maxDistance, nearer);
        if (target == null) {
            Ln.w("Camera focus distance not available yet");
            return false;
        }
        builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
        builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, target);
        Ln.i("Request manual focus distance: " + target);
        return true;
    }

    void restore(CaptureRequest request) {
        builder.set(CaptureRequest.CONTROL_AF_MODE, request.get(CaptureRequest.CONTROL_AF_MODE));
        if (pointSupported) {
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, request.get(CaptureRequest.CONTROL_AF_REGIONS));
        }
        if (maxDistance > 0) {
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, request.get(CaptureRequest.LENS_FOCUS_DISTANCE));
        }
    }

    boolean reset() {
        if (!pointSupported && maxDistance <= 0) {
            return false;
        }
        restore(defaults);
        return true;
    }
}
