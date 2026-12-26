package com.backlog.app

import com.backlog.app.ui.settings.paragraphs
import org.junit.Assert.assertEquals
import org.junit.Test

/** How a licence's 80-column text is set on a narrow screen (8.6). */
class LicenceTextTest {
    @Test fun longLinesRunOnAndShortOnesEndWhereTheyDid() {
        val text = "Copyright (c) 2004 QOS.ch\r\nAll rights reserved.\r\n\r\n" +
            "  Permission is  hereby granted,  free of charge, to any person obtaining\n  a copy of this software.\n   \nThe end"
        assertEquals(
            listOf(
                "Copyright (c) 2004 QOS.ch\nAll rights reserved.",
                "Permission is hereby granted, free of charge, to any person obtaining a copy of this software.",
                "The end",
            ),
            text.paragraphs(),
        )
    }
}
