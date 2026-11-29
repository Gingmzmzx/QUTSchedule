package com.netessx.qutschedule.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PrefsLeadsTest {

    @Test
    public void sortsAndDeduplicates() {
        assertEquals("4320,1440,480", Prefs.normalizeLeads("480, 1440,4320,1440"));
    }

    @Test
    public void dropsInvalidValues() {
        assertEquals("60,30", Prefs.normalizeLeads("abc,-5,0,30,60,999999"));
    }

    @Test
    public void fallsBackToDefaults() {
        assertEquals("4320,1440,480,300,180", Prefs.normalizeLeads(""));
        assertEquals("4320,1440,480,300,180", Prefs.normalizeLeads(null));
    }

    @Test
    public void parsesListForScheduling() {
        Prefs prefs = new Prefs();
        prefs.todoReminderLeads = "1440,60";
        assertEquals(2, prefs.leadList().size());
        assertTrue(prefs.leadList().contains(1440));
        assertTrue(prefs.leadList().contains(60));
    }
}
