package app.grappin

import app.grappin.reader.ReaderLogic
import app.grappin.ui.FileActions
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileActionsTest {
    @Test fun aNameWithoutAKnownTypeIsProbedForAnEpub() {
        assertTrue(FileActions.needsTypeProbe("Book", "application/octet-stream"))
        assertTrue(FileActions.needsTypeProbe("Book.xyz", "application/octet-stream"))
        assertFalse(FileActions.needsTypeProbe("Song.mp3", "audio/mpeg"))
        assertFalse(FileActions.needsTypeProbe("Doc.pdf", "application/pdf"))
    }

    @Test fun theEpubTypeAloneIsEnough() {
        assertTrue(ReaderLogic.isEpub(null, "application/epub+zip"))
        assertTrue(ReaderLogic.isEpub("Book", "application/epub+zip"))
        assertFalse(ReaderLogic.isEpub("Book", null))
    }
}
