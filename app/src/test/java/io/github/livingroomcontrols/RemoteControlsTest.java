package io.github.livingroomcontrols;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static io.github.livingroomcontrols.ControlConfig.Operation.*;
import static org.junit.Assert.*;

public final class RemoteControlsTest {
    private final FakeClock clock = new FakeClock();
    private final List<ControlConfig.Operation> performed = new ArrayList<>();
    private PressRecognizer input;

    @Before public void setup() {
        input = new PressRecognizer(clock, action -> performed.add(action.operation()));
    }

    @Test public void singleWaitsForDoubleWindow() {
        assertTrue(input.down(7, 0, fullBinding(), 300, 650));
        assertTrue(input.up(7));
        clock.advance(299);
        assertTrue(performed.isEmpty());
        clock.advance(1);
        assertEquals(List.of(CURSOR), performed);
    }

    @Test public void doubleSuppressesSinglesAndLongPress() {
        input.down(7, 0, fullBinding(), 300, 650);
        input.up(7);
        clock.advance(38);
        input.down(7, 0, fullBinding(), 300, 650);
        input.up(7);
        clock.advance(800);
        assertEquals(List.of(APP_DOCK), performed);
    }

    @Test public void longIgnoresRepeatAndDoesNotFireSingleOnRelease() {
        input.down(7, 0, fullBinding(), 300, 650);
        input.down(7, 1, fullBinding(), 300, 650);
        clock.advance(650);
        input.down(7, 2, fullBinding(), 300, 650);
        input.up(7);
        clock.advance(650);
        assertEquals(List.of(CLOCK), performed);
    }

    @Test public void cancelStopsPendingActions() {
        input.down(7, 0, fullBinding(), 300, 650);
        input.up(7);
        input.reset();
        clock.advance(1000);
        assertFalse(input.up(7));
        assertTrue(performed.isEmpty());
    }

    @Test public void foregroundAndScanHavePrecedenceAndExclusions() {
        ControlConfig.Binding all = fullBinding();
        ControlConfig.Binding scan = new ControlConfig.Binding("scan", 23, 100, "", action(HOME), action(NONE), action(NONE));
        ControlConfig.Binding local = new ControlConfig.Binding("local", 23, 0, "com.imgo.pad", action(CURSOR), action(NONE), action(NONE));
        ControlConfig settings = new ControlConfig(List.of(all, scan, local), List.of("com.no.input"), List.of(),
                40, 300, 650, ControlConfig.KeyScope.BLACKLIST);
        assertEquals(local, settings.find(23, 100, "com.imgo.pad"));
        assertEquals(scan, settings.find(23, 100, "com.other.app"));
        assertEquals(all, settings.find(23, 0, "com.other.app"));
        assertNull(settings.find(23, 0, "com.no.input"));
        assertEquals(3, settings.save(local).bindings().size());
    }

    @Test public void cursorStaysWithinRotatedDisplay() {
        PointerPosition pointer = new PointerPosition();
        pointer.fit(1920, 1080);
        assertEquals(959.5f, pointer.x(), 0.01f);
        pointer.move(1, -1, 200, 4000);
        assertEquals(1919f, pointer.x(), 0.01f);
        assertEquals(0f, pointer.y(), 0.01f);
        pointer.fit(1080, 1920);
        assertEquals(1079f, pointer.x(), 0.01f);
        assertEquals(0f, pointer.y(), 0.01f);
    }

    @Test public void macroInterpolationTreatsRegexMetacharactersAsLiteralValues() {
        assertEquals("$32 \\ (42)", MacroProgram.expand("{cost} ({id})", key -> key.equals("cost") ? "$32 \\" : "42"));
        var gt = new MacroProgram.Compare("{width}", MacroProgram.Comparator.GT, "599.5");
        var eq = new MacroProgram.Compare("{app}", MacroProgram.Comparator.EQ, "pad");
        assertTrue(new MacroProgram.Group(true, List.of(gt, eq)).test(key -> key.equals("width") ? "617" : "pad"));
        assertFalse(new MacroProgram.Group(true, List.of(gt, eq)).test(key -> key.equals("width") ? "540" : "pad"));
    }

    @Test public void displayMatcherKeepsFractionalRatesSeparate() {
        var rates = List.of(new DisplayModes.Mode(1, 1920, 1080, 24f),
                new DisplayModes.Mode(2, 1920, 1080, 23.976f), new DisplayModes.Mode(3, 3840, 2160, 25f));
        assertEquals(2, DisplayModes.choose(rates, 23.976f, 1920, 1080, false).id());
        assertNull(DisplayModes.choose(rates, 25f, 1920, 1080, false));
        assertEquals(3, DisplayModes.choose(rates, 25f, 1920, 1080, true).id());
    }

    @Test public void adbPublicKeyHasAndroidWireFormat() throws Exception {
        var generator = java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var key = (java.security.interfaces.RSAPublicKey) generator.generateKeyPair().getPublic();
        byte[] encoded = LocalAdb.publicKey(key);
        String text = new String(encoded, java.nio.charset.StandardCharsets.US_ASCII);
        assertTrue(text.endsWith(" living-room-controls@android-tv\0"));
        byte[] packed = java.util.Base64.getDecoder().decode(text.split(" ")[0]);
        assertEquals(524, packed.length);
        var fields = java.nio.ByteBuffer.wrap(packed).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assertEquals(64, fields.getInt());
        assertEquals(key.getPublicExponent().intValue(), fields.getInt(520));
        for (int index = 0; index < 16; index++) assertEquals(key.getModulus().shiftRight(index * 8).byteValue(), packed[index + 8]);
    }
    @Test public void estimatesFrameRateAndRejectsInsufficientSamples() {
        StringBuilder samples = new StringBuilder("16666667\n");
        for (long n = 0; n < 15; n++) samples.append(1000000000 + n * 41666667).append(" 0 0\n");
        assertEquals(24f, FrameSampling.framesPerSecond(samples.toString()), 0.001f);
        assertTrue(Float.isNaN(FrameSampling.framesPerSecond("16666667\n1 2 3\n")));
        assertEquals("'don'\"'\"'t'", FrameSampling.quoted("don't"));
    }
    @Test public void arithmeticUsesPrecedenceAndRejectsInvalidInput() {
        assertEquals("9.5", Arithmetic.evaluate("2 + (15 - 9) * 1.25"));
        assertEquals("-2", Arithmetic.evaluate("-(9 % 5) / 2"));
        assertThrows(ArithmeticException.class, () -> Arithmetic.evaluate("2 / 0"));
        assertThrows(IllegalArgumentException.class, () -> Arithmetic.evaluate("(3 + 2"));
    }
    @Test public void pointerCanWrapAndStaysClampedWhenDisabled() {
        PointerPosition pointer = new PointerPosition();
        pointer.fit(100, 50);
        pointer.move(-1, 1, 0, 55, true);
        assertEquals(94.5f, pointer.x(), 0.01f);
        assertEquals(29.5f, pointer.y(), 0.01f);
        pointer.move(1, 1, 0, 55, false);
        assertEquals(99f, pointer.x(), 0.01f);
        assertEquals(49f, pointer.y(), 0.01f);
    }
    private static ControlConfig.Action action(ControlConfig.Operation operation) { return new ControlConfig.Action(operation, ""); }
    private static ControlConfig.Binding fullBinding() {
        return new ControlConfig.Binding("general", 23, 0, "", action(CURSOR), action(APP_DOCK), action(CLOCK));
    }

    private static final class FakeClock implements PressRecognizer.Scheduler {
        record Event(Runnable callback, long due) {}
        final List<Event> events = new ArrayList<>();
        long now;

        @Override public void schedule(Runnable callback, long wait) { events.add(new Event(callback, now + wait)); }
        @Override public void cancel(Runnable callback) { events.removeIf(event -> event.callback() == callback); }

        void advance(long delta) {
            long target = now + delta;
            Event next;
            while ((next = events.stream().min(Comparator.comparingLong(Event::due)).orElse(null)) != null && next.due() <= target) {
                events.remove(next);
                now = next.due();
                next.callback().run();
            }
            now = target;
        }
    }
}




