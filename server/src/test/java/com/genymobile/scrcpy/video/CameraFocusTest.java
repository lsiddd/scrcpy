package com.genymobile.scrcpy.video;

import com.genymobile.scrcpy.control.PositionMapper;
import com.genymobile.scrcpy.model.Orientation;
import com.genymobile.scrcpy.model.Point;
import com.genymobile.scrcpy.model.Position;
import com.genymobile.scrcpy.model.Size;
import com.genymobile.scrcpy.util.AffineMatrix;

import org.junit.Assert;
import org.junit.Test;

public class CameraFocusTest {
    private static final Size STREAM = new Size(1920, 1080);
    private static final Size SENSOR = new Size(4080, 3060);

    @Test
    public void testWideStream() {
        Assert.assertEquals(new Point(2040, 1530), CameraFocus.toSensor(new Point(960, 540), STREAM, SENSOR));
        Assert.assertEquals(new Point(0, 383), CameraFocus.toSensor(new Point(0, 0), STREAM, SENSOR));
        Assert.assertEquals(new Point(4079, 2678), CameraFocus.toSensor(new Point(1920, 1080), STREAM, SENSOR));
    }

    @Test
    public void testNarrowStream() {
        Size square = new Size(1000, 1000);
        Assert.assertEquals(new Point(510, 0), CameraFocus.toSensor(new Point(0, 0), square, SENSOR));
        Assert.assertEquals(new Point(2040, 1530), CameraFocus.toSensor(new Point(500, 500), square, SENSOR));
    }

    @Test
    public void testRotatedCapture() {
        VideoFilter filter = new VideoFilter(STREAM);
        filter.addOrientation(Orientation.Orient90);
        PositionMapper mapper = PositionMapper.create(filter.getOutputSize(), filter.getInverseTransform(), STREAM);
        Position click = new Position(270, 480, 1080, 1920);
        Assert.assertEquals(new Point(1020, 2104), CameraFocus.mapPosition(mapper, click, STREAM, SENSOR));
        Position stale = new Position(270, 480, 1920, 1080);
        Assert.assertNull(CameraFocus.mapPosition(mapper, stale, STREAM, SENSOR));
    }

    @Test
    public void testMirroredCapture() {
        VideoFilter filter = new VideoFilter(STREAM);
        filter.addOrientation(Orientation.Flip0);
        PositionMapper mapper = PositionMapper.create(filter.getOutputSize(), filter.getInverseTransform(), STREAM);
        Position click = new Position(480, 540, 1920, 1080);
        Assert.assertEquals(new Point(3060, 1530), CameraFocus.mapPosition(mapper, click, STREAM, SENSOR));
    }

    @Test
    public void testOutsideStream() {
        Assert.assertNull(CameraFocus.toSensor(new Point(-1, 0), STREAM, SENSOR));
        Assert.assertNull(CameraFocus.toSensor(new Point(0, 1081), STREAM, SENSOR));
    }

    @Test
    public void testCroppedCapture() {
        PositionMapper mapper = new PositionMapper(new Size(960, 540), new AffineMatrix(1, 0, 0, 1, 480, 270));
        Assert.assertNull(CameraFocus.mapPosition(mapper, new Position(-100, 270, 960, 540), STREAM, SENSOR));
        Assert.assertNull(CameraFocus.mapPosition(mapper, new Position(960, 541, 960, 540), STREAM, SENSOR));
        Assert.assertEquals(new Point(2040, 1530), CameraFocus.mapPosition(mapper, new Position(480, 270, 960, 540), STREAM, SENSOR));
    }
}
