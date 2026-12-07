package com.fastshare.app.ui.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GallerySelectionTest {
    @Test
    fun tapWithNothingSelectedSelectsThePhoto() {
        assertEquals("a", toggleSingle(null, "a"))
    }

    @Test
    fun tapOnTheSelectedPhotoClearsTheSelection() {
        assertNull(toggleSingle("a", "a"))
    }

    @Test
    fun tapOnAnotherPhotoMovesTheSingleSelection() {
        assertEquals("b", toggleSingle("a", "b"))
    }

    @Test
    fun shelfWithoutPickKeepsTheLoadedOrder() {
        assertEquals(listOf("a", "b"), withPickedFirst(null, listOf("a", "b", "c"), 2))
    }

    @Test
    fun pickedPhotoOnThePageMovesFirstWithoutDuplicate() {
        assertEquals(listOf("c", "a", "b"), withPickedFirst("c", listOf("a", "b", "c"), 3))
    }

    @Test
    fun olderPickedPhotoIsAddedAndTheShelfStaysBounded() {
        assertEquals(listOf("z", "a"), withPickedFirst("z", listOf("a", "b"), 2))
    }
}
