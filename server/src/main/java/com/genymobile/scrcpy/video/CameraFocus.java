package com.genymobile.scrcpy.video;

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
import android.os.Build;

import java.util.Arrays;

@TargetApi(Build.VERSION_CODES.S)
final class CameraFocus {
    private final CaptureRequest.Builder builder;
    private final CaptureRequest defaults;
    private final PositionMapper mapper;
    private final Size captureSize;
    private final Rect sensor;
    private final boolean pointSupported;
    private final float maxDistance;
    private float distance;
    private boolean manual;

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
        Float minimum = characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        pointSupported = sensor != null && regions != null && regions > 0 && modes != null
                && Arrays.stream(modes).anyMatch(mode -> mode == CaptureRequest.CONTROL_AF_MODE_AUTO);
        boolean supportsOff = modes != null && Arrays.stream(modes).anyMatch(mode -> mode == CaptureRequest.CONTROL_AF_MODE_OFF);
        maxDistance = supportsOff && minimum != null ? minimum : 0;
    }

    // Camera2 metering coordinates already include CONTROL_ZOOM_RATIO. Only the
    // center crop from the sensor aspect ratio to the stream remains.
    static Point toSensor(Point point, Size stream, Size array) {
        int w = stream.getWidth();
        int h = stream.getHeight();
        if (point == null || point.getX() < 0 || point.getX() > w || point.getY() < 0 || point.getY() > h) {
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
        Point center = toSensor(mapper.map(position), captureSize, new Size(sensor.width(), sensor.height()));
        if (center == null) {
            return false;
        }

        int side = Math.max(1, Math.min(sensor.width(), sensor.height()) / 12);
        int x = Math.max(0, Math.min(center.getX() - side / 2, sensor.width() - side));
        int y = Math.max(0, Math.min(center.getY() - side / 2, sensor.height() - side));
        MeteringRectangle region = new MeteringRectangle(x, y, side, side, MeteringRectangle.METERING_WEIGHT_MAX);
        manual = false;
        builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, defaults.get(CaptureRequest.LENS_FOCUS_DISTANCE));
        builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO);
        builder.set(CaptureRequest.CONTROL_AF_REGIONS, new MeteringRectangle[]{region});
        Ln.i("Focus at " + center);
        return true;
    }

    void onCaptureCompleted(CaptureResult result) {
        // Do not let delayed results overwrite manual steps still in flight.
        if (!manual && maxDistance > 0) {
            Float current = result.get(CaptureResult.LENS_FOCUS_DISTANCE);
            if (current != null && current >= 0 && current <= maxDistance) {
                distance = current;
            }
        }
    }

    static float step(float value, float limit, boolean nearer) {
        float delta = limit / 50;
        return Math.max(0, Math.min(limit, value + (nearer ? delta : -delta)));
    }

    boolean move(boolean nearer) {
        if (maxDistance <= 0) {
            Ln.w("This camera does not support manual focus");
            return false;
        }
        manual = true;
        distance = step(distance, maxDistance, nearer);
        builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
        builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, distance);
        Ln.i("Manual focus distance: " + distance);
        return true;
    }

    boolean reset() {
        manual = false;
        builder.set(CaptureRequest.CONTROL_AF_MODE, defaults.get(CaptureRequest.CONTROL_AF_MODE));
        if (pointSupported) {
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, defaults.get(CaptureRequest.CONTROL_AF_REGIONS));
        }
        builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, defaults.get(CaptureRequest.LENS_FOCUS_DISTANCE));
        Ln.i("Restored default camera focus");
        return true;
    }
}
