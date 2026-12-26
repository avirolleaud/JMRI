package jmri.jmrix.lenz;

import jmri.NamedBeanHandleManager;
import jmri.Turnout;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * XNetTurnout when a broadcast is taken for the reply: the traffic controller
 * is satisfied, the turnout gets neither a reply nor a timeout.
 */
public class XNetTurnoutWatchdogTest {

    // turnout 22
    private static final String CLOSED_ON = "52 05 8A DD";
    private static final String CLOSED_OFF = "52 05 82 D5";

    private static final int INTERVAL = 100;

    private XNetInterfaceScaffold lnis;
    private XNetTurnout t;

    @Test
    public void testOffSentWhenReplyToCommandNeverArrives() {
        t.setCommandedState(Turnout.CLOSED);
        assertEquals(CLOSED_ON, lnis.outbound.elementAt(0).toString());
        t.message(lnis.outbound.elementAt(0));

        waitForMessages(2);
        assertEquals(CLOSED_OFF, lnis.outbound.elementAt(1).toString());
        assertEquals(Turnout.INCONSISTENT, t.getKnownState(), "command not confirmed");
        JUnitAppender.assertWarnMessageStartsWith("Turnout XT22: no reply to the command, sending OFF");

        t.message(lnis.outbound.elementAt(1));
        t.message(new XNetReply("01 04 05"));
        assertEquals(XNetTurnout.IDLE, t.internalState);
    }

    @Test
    public void testOffRepeatedWhenReplyToOffNeverArrives() {
        t.setCommandedState(Turnout.CLOSED);
        t.message(lnis.outbound.elementAt(0));
        t.message(new XNetReply("01 04 05"));
        // two OFF messages, see XNetTurnoutTimeoutTest
        assertEquals(3, lnis.outbound.size());
        t.message(lnis.outbound.elementAt(1));
        t.message(lnis.outbound.elementAt(2));

        waitForMessages(4);
        assertEquals(CLOSED_OFF, lnis.outbound.elementAt(3).toString());
        t.message(lnis.outbound.elementAt(3));
        t.message(new XNetReply("01 04 05"));
        assertEquals(XNetTurnout.IDLE, t.internalState);
    }

    @Test
    public void testNothingSentWhenRepliesArrive() {
        t.setCommandedState(Turnout.CLOSED);
        t.message(lnis.outbound.elementAt(0));
        t.message(new XNetReply("01 04 05"));
        t.message(lnis.outbound.elementAt(1));
        t.message(lnis.outbound.elementAt(2));
        t.message(new XNetReply("01 04 05"));

        JUnitUtil.waitFor(5 * INTERVAL);
        assertEquals(3, lnis.outbound.size());
        assertEquals(Turnout.CLOSED, t.getKnownState());
    }

    private void waitForMessages(int count) {
        JUnitUtil.waitFor(() -> lnis.outbound.size() >= count, "message sent");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetInstanceManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        jmri.InstanceManager.store(new NamedBeanHandleManager(), NamedBeanHandleManager.class);
        lnis = new XNetInterfaceScaffold(new LenzCommandStation());
        t = new XNetTurnout("X", 22, lnis);
        // drop the request for the current state sent by the constructor
        lnis.outbound.clear();
        t.setWatchdogInterval(INTERVAL);
    }

    @AfterEach
    public void tearDown() {
        lnis.terminateThreads();
        lnis = null;
        t.dispose();
        t = null;
        JUnitUtil.tearDown();
    }

}
