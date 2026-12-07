package com.fastshare.app.ui.gallery

/** Single selection: tapping the selected item clears it, tapping another item replaces it. */
fun <T> toggleSingle(current: T?, tapped: T): T? = if (current == tapped) null else tapped

/** The picked photo leads the shelf even when it is older than the loaded page; no duplicates. */
fun <T> withPickedFirst(picked: T?, loaded: List<T>, max: Int): List<T> =
    if (picked == null) loaded.take(max) else (listOf(picked) + loaded.filter { it != picked }).take(max)
