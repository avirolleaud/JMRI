package jmri.jmrix.lenz;

import java.io.IOException;

import jmri.NamedBeanHandleManager;
import jmri.Turnout;
import jmri.util.JUnitUtil;
import jmri.util.JUnitAppender;

import org.junit.jupiter.api.*;
import org.slf4j.event.Level;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * XNetTurnout when a reply is missing or is an error. These tests go through a
 * real XNetPacketizer, as the way a timeout reaches the turnout depends on the
 * queue the message was sent through.
 */
public class XNetTurnoutTimeoutTest {

    // turnout 22
    private static final int[] CLOSED_ON = {0x52, 0x05, 0x8A, 0xDD};
    private static final int[] CLOSED_OFF = {0x52, 0x05, 0x82, 0xD5};
    private static final int[] THROWN_ON = {0x52, 0x05, 0x8B, 0xDC};
    private static final int[] THROWN_OFF = {0x52, 0x05, 0x83, 0xD4};

    // status of turnouts 21 and 22: 22 is closed
    private static final int[] FEEDBACK_CLOSED = {0x42, 0x05, 0x25, 0x62};
    private static final int[] STATUS_REQUEST = {0x42, 0x05, 0x80, 0xC7};

    private static final int[] CS_STATUS_REQUEST = {0x21, 0x24, 0x05};

    private static final int[] OK = {0x01, 0x04, 0x05};
    private static final int[] BUSY = {0x61, 0x81, 0xE0};

    private XNetPacketizer tc;
    private XNetPortControllerScaffold port;
    private XNetTurnout t;

    // In the default (MONITORING) feedback mode an OK reply to the ON queues
    // two OFF messages: the second one comes from the KnownState listener.

    @Test
    public void testOffRepeatedWhenItsReplyIsLost() {
        t.setCommandedState(Turnout.CLOSED);
        expect(CLOSED_ON);
        reply(OK);
        expect(CLOSED_OFF); // no reply
        expect(CLOSED_OFF); // no reply
        expect(CLOSED_OFF); // sent because of the timeout
        reply(OK);
        expect(CLOSED_OFF); // queued behind the previous one
        reply(OK);
        JUnitUtil.waitFor(() -> t.internalState == XNetTurnout.IDLE, "idle");
        assertEquals(Turnout.CLOSED, t.getKnownState());
    }

    @Test
    public void testOffSentWhenCommandReplyIsLost() {
        t.setCommandedState(Turnout.CLOSED);
        expect(CLOSED_ON);
        // no reply
        expect(CLOSED_OFF);
        assertEquals(Turnout.INCONSISTENT, t.getKnownState(), "command not confirmed");
        reply(OK);
        JUnitUtil.waitFor(() -> tc.isAtRest(), "reply handled");
        // the command is not sent again when the status of the turnout
        // comes back as unknown
        t.message(new XNetReply("42 05 00 47"));
        // the turnout is usable again
        t.setCommandedState(Turnout.THROWN);
        expect(THROWN_ON);
        reply(OK);
        expect(THROWN_OFF);
        reply(OK);
        expect(THROWN_OFF);
        reply(OK);
        JUnitUtil.waitFor(() -> t.getKnownState() == Turnout.THROWN, "known state");
    }

    @Test
    public void testExactModeKnownStateNotClaimedAfterLostCommand() {
        t.setFeedbackMode(Turnout.EXACT);
        t.setCommandedState(Turnout.CLOSED);
        expect(CLOSED_ON);
        // no reply
        expect(CLOSED_OFF);
        reply(OK);
        JUnitUtil.waitFor(() -> tc.isAtRest(), "reply handled");
        // the status of the turnout comes back as unknown
        t.message(new XNetReply("42 05 00 47"));
        assertEquals(Turnout.INCONSISTENT, t.getKnownState(), "command not confirmed");
    }

    @Test
    public void testOffRepeatedWhenCommandStationIsBusy() {
        t.setCommandedState(Turnout.CLOSED);
        expect(CLOSED_ON);
        reply(OK);
        expect(CLOSED_OFF);
        reply(BUSY);
        expect(CLOSED_OFF);
        reply(BUSY);
        expect(CLOSED_OFF); // sent because of the busy reply
        reply(OK);
        expect(CLOSED_OFF); // queued behind the previous one
        reply(OK);
        JUnitUtil.waitFor(() -> t.internalState == XNetTurnout.IDLE, "idle");
        JUnitAppender.assertErrorMessageStartsWith("Automatic Recovery from Error Message");
        JUnitAppender.assertErrorMessageStartsWith("Automatic Recovery from Error Message");
    }

    @Test
    public void testOffSwitchesOffTheOutputWhichWasSwitchedOn() {
        t.setCommandedState(Turnout.THROWN);
        expect(THROWN_ON);
        // second command before the first one is answered
        t.setCommandedState(Turnout.CLOSED);
        reply(OK);
        expect(THROWN_OFF);
        reply(OK);
        expect(CLOSED_ON);
        assertEquals(Turnout.INCONSISTENT, t.getKnownState(), "second command not confirmed");
        reply(OK);
        expect(CLOSED_OFF);
        reply(OK);
        expect(CLOSED_OFF);
        reply(OK);
        JUnitUtil.waitFor(() -> t.getKnownState() == Turnout.CLOSED, "known state");
    }

    @Test
    public void testInvertedTurnoutOffSwitchesOffTheOutputWhichWasSwitchedOn() {
        t.setInverted(true);
        t.setCommandedState(Turnout.THROWN);
        expect(CLOSED_ON);
        // second command before the first one is answered
        t.setCommandedState(Turnout.CLOSED);
        reply(OK);
        expect(CLOSED_OFF);
        reply(OK);
        expect(THROWN_ON);
        assertEquals(Turnout.INCONSISTENT, t.getKnownState(), "second command not confirmed");
        reply(OK);
        expect(THROWN_OFF);
        reply(OK);
        expect(THROWN_OFF);
        reply(OK);
        JUnitUtil.waitFor(() -> t.getKnownState() == Turnout.CLOSED, "known state");
    }

    @Test
    public void testNewCommandNotReportedAsKnownBeforeItIsSent() {
        t.setCommandedState(Turnout.CLOSED);
        expect(CLOSED_ON);
        // the status of the turnout arrives, the OK never does
        reply(FEEDBACK_CLOSED);
        expect(CLOSED_OFF);
        // new command while the OFF is waiting for its reply
        t.setCommandedState(Turnout.THROWN);
        // the same status again, as when the other turnout of the pair moves
        reply(FEEDBACK_CLOSED);
        expect(CLOSED_OFF);
        assertEquals(Turnout.THROWN, t.getCommandedState(), "command kept");
        assertEquals(Turnout.INCONSISTENT, t.getKnownState(), "command not sent yet");
        reply(OK); // for the earlier OFF
        expect(CLOSED_OFF);
        reply(OK);
        expect(THROWN_ON);
        assertEquals(Turnout.INCONSISTENT, t.getKnownState(), "command not confirmed");
        reply(OK);
        expect(THROWN_OFF);
        reply(OK);
        expect(THROWN_OFF);
        reply(OK);
        JUnitUtil.waitFor(() -> t.getKnownState() == Turnout.THROWN, "known state");
    }

    @Test
    public void testReplyToEarlierOffIsIgnored() {
        // DIRECT mode sends two OFF messages for each command
        t.setFeedbackMode(Turnout.DIRECT);
        t.setCommandedState(Turnout.CLOSED);
        expect(CLOSED_ON);
        reply(OK);
        expect(CLOSED_OFF);
        reply(OK); // must not be taken as the reply to the queued OFF
        expect(CLOSED_OFF);
        reply(BUSY);
        expect(CLOSED_OFF);
        reply(OK);
        JUnitUtil.waitFor(() -> t.internalState == XNetTurnout.IDLE, "idle");
        JUnitAppender.assertErrorMessageStartsWith("Automatic Recovery from Error Message");
    }

    @Test
    public void testKnownStateNotClaimedWhenReplyToSecondCommandIsLost() {
        t.setCommandedState(Turnout.THROWN);
        expect(THROWN_ON);
        t.setCommandedState(Turnout.CLOSED);
        reply(OK);
        expect(THROWN_OFF);
        reply(OK);
        expect(CLOSED_ON); // no reply
        expect(CLOSED_OFF);
        reply(OK);
        JUnitUtil.waitFor(() -> t.internalState == XNetTurnout.IDLE, "idle");
        assertEquals(Turnout.INCONSISTENT, t.getKnownState(), "command not confirmed");
    }

    @Test
    public void testOtherMessagesSentBetweenUnansweredOffs() {
        t.setCommandedState(Turnout.CLOSED);
        expect(CLOSED_ON);
        reply(OK);
        expect(CLOSED_OFF); // never answered
        for (int i = 0; i < 3; i++) {
            tc.sendXNetMessage(XNetMessage.getCSStatusRequestMessage(), null);
            expect(CS_STATUS_REQUEST); // before the OFF is repeated
            reply(OK);
            expect(CLOSED_OFF); // never answered
        }
    }

    // The two tests below check that repeating the OFF does not snowball: each
    // OFF which fails is replaced by at most one new one, so no more than one
    // is ever waiting behind the one being sent.

    @Test
    public void testOffDoesNotPileUpWhenCommandStationStaysSilent() {
        t.setCommandedState(Turnout.CLOSED);
        expect(CLOSED_ON);
        reply(OK);
        for (int i = 0; i < 12; i++) {
            expect(CLOSED_OFF); // never answered
            assertTrue(tc.highPriorityQueue.size() <= 1, "OFF messages piling up");
        }
    }

    @Test
    public void testOffDoesNotPileUpWhenCommandStationStaysBusy() {
        // the retry delay of the traffic controller grows by 100 ms each time
        XNetMessage.setXNetMessageTimeout(5000);
        t.setCommandedState(Turnout.CLOSED);
        expect(CLOSED_ON);
        reply(OK);
        expect(CLOSED_OFF);
        for (int i = 0; i < 12; i++) {
            reply(BUSY);
            expect(CLOSED_OFF);
            JUnitAppender.assertErrorMessageStartsWith("Automatic Recovery from Error Message");
            assertTrue(tc.highPriorityQueue.size() <= 1, "OFF messages piling up");
        }
    }

    private void expect(int[] expected) {
        assertDoesNotThrow(() -> {
            JUnitUtil.waitFor(() -> {
                try {
                    return port.tostream.available() >= expected.length;
                } catch (IOException e) {
                    return false;
                }
            }, "message sent");
            int[] sent = new int[expected.length];
            for (int i = 0; i < sent.length; i++) {
                sent[i] = port.tostream.readByte() & 0xff;
            }
            assertArrayEquals(expected, sent);
        });
    }

    private void reply(int[] bytes) {
        assertDoesNotThrow(() -> {
            for (int b : bytes) {
                port.tistream.write(b);
            }
            port.tistream.flush();
        });
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetInstanceManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        jmri.InstanceManager.store(new NamedBeanHandleManager(), NamedBeanHandleManager.class);
        XNetMessage.setXNetMessageTimeout(1000);
        tc = new XNetPacketizer(new LenzCommandStation());
        port = new XNetPortControllerScaffold();
        tc.connectPort(port);
        t = new XNetTurnout("XT", 22, tc);
        // The constructor asks for the current state. The answer is a
        // broadcast, so nothing waits for it: a reply written here could be
        // read late and be taken for the reply to the first command.
        expect(STATUS_REQUEST);
        JUnitUtil.waitFor(() -> tc.isAtRest(), "status request sent");
    }

    @AfterEach
    public void tearDown() {
        tc.terminateThreads();
        tc = null;
        t.dispose();
        t = null;
        port = null;
        XNetMessage.setXNetMessageTimeout(5000);
        // timeouts are expected here
        JUnitAppender.clearBacklog(Level.WARN);
        JUnitUtil.tearDown();
    }

}
