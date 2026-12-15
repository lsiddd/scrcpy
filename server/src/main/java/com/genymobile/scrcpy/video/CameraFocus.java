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
        builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO);
        builder.set(CaptureRequest.CONTROL_AF_REGIONS, new MeteringRectangle[]{region});
        Ln.i("Focus at " + center);
        return true;
    }

    void restore(CaptureRequest request) {
        builder.set(CaptureRequest.CONTROL_AF_MODE, request.get(CaptureRequest.CONTROL_AF_MODE));
        if (pointSupported) {
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, request.get(CaptureRequest.CONTROL_AF_REGIONS));
        }
    }

    boolean reset() {
        if (!pointSupported) {
            return false;
        }
        restore(defaults);
        return true;
    }
}
