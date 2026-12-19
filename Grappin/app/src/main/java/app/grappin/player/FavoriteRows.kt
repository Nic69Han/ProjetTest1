package app.grappin.player

import app.grappin.data.FavoriteEntity

/** The Room adapter of the favourites logic: the stored row and the neutral [FavoriteRow] the core works on. */
fun FavoriteEntity.toRow(): FavoriteRow = FavoriteRow(location, addedAt, title, subtitle, thumbnailUrl, kind, durationMs)

fun FavoriteRow.toEntity(): FavoriteEntity = FavoriteEntity(location, addedAt, title, subtitle, thumbnailUrl, kind, durationMs)
