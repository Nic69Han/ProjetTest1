package app.grappin.player

/** A favourite: its [location] and the library item when the file is still there ([item] null: the file is gone, the row is shown dimmed). */
data class FavoriteEntry(val location: String, val item: LibraryItem?)
