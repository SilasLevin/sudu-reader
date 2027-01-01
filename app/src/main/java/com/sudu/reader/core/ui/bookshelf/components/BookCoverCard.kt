package com.sudu.reader.core.ui.bookshelf.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sudu.reader.R
import com.sudu.reader.core.data.db.entity.BookEntity
import com.sudu.reader.core.ui.theme.LiteraryCoverPalettes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

private object CoverBitmapCache {
    private val cache = object : LruCache<String, Bitmap>(12 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    suspend fun load(path: String): Bitmap? = withContext(Dispatchers.IO) {
        cache.get(path)?.let { if (!it.isRecycled) return@withContext it }
        val file = File(path)
        if (!file.exists()) return@withContext null
        val bmp = runCatching { BitmapFactory.decodeFile(path) }.getOrNull() ?: return@withContext null
        cache.put(path, bmp)
        bmp
    }
}

@Composable
fun BookCoverArt(
    book: BookEntity,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    var coverBitmap by remember(book.coverPath) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(book.coverPath) {
        val path = book.coverPath
        coverBitmap = if (path != null) CoverBitmapCache.load(path) else null
    }

    val shape = RoundedCornerShape(
        topStart = if (compact) 3.dp else 4.dp,
        bottomStart = if (compact) 3.dp else 4.dp,
        topEnd = if (compact) 6.dp else 8.dp,
        bottomEnd = if (compact) 6.dp else 8.dp
    )

    Box(
        modifier = modifier
            .shadow(
                elevation = if (compact) 2.dp else 4.dp,
                shape = shape,
                ambientColor = Color(0x33000000),
                spotColor = Color(0x33000000)
            )
            .clip(shape)
    ) {
        val bmp = coverBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = book.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(if (compact) 5.dp else 8.dp)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(Color(0x33000000), Color(0x18FFFFFF), Color.Transparent)
                        )
                    )
            )
        } else {
            TypographicPaperCover(book = book, compact = compact)
        }

        if (!compact) {
            Surface(
                color = Color(0xB823201C),
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
            ) {
                Text(
                    text = book.format,
                    color = Color(0xFFFAF7F2),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
        }
    }
}

@Composable
private fun TypographicPaperCover(book: BookEntity, compact: Boolean = false) {
    val palette = LiteraryCoverPalettes[abs(book.coverSeed) % LiteraryCoverPalettes.size]
    val spineWidth = if (compact) 5.dp else 10.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(spineWidth)
                .background(palette.spine)
        )
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .padding(start = spineWidth)
                .width(1.dp)
                .background(Color(0x22000000))
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = if (compact) 9.dp else 18.dp,
                    end = if (compact) 4.dp else 10.dp,
                    top = if (compact) 6.dp else 16.dp,
                    bottom = if (compact) 6.dp else 14.dp
                )
                .border(
                    width = if (compact) 0.5.dp else 0.75.dp,
                    color = palette.accent.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(2.dp)
                )
                .padding(if (compact) 4.dp else 8.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = if (compact) Arrangement.spacedBy(4.dp) else Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .width(if (compact) 10.dp else 18.dp)
                        .height(if (compact) 1.5.dp else 2.dp)
                        .background(palette.accent)
                )
                Text(
                    text = book.title,
                    color = palette.title,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = if (compact) 8.5.sp else 13.sp,
                    lineHeight = if (compact) 10.5.sp else 18.sp,
                    maxLines = if (compact) 4 else 4,
                    overflow = TextOverflow.Ellipsis
                )
                if (!compact) {
                    Text(
                        text = book.author.ifBlank { "" },
                        color = palette.title.copy(alpha = 0.65f),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookGridItem(
    book: BookEntity,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .then(
                if (selectionMode && selected) {
                    Modifier
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
                        .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
                } else {
                    Modifier
                }
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(4.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.70f)
        ) {
            BookCoverArt(
                book = book,
                modifier = Modifier.fillMaxSize()
            )
            if (selectionMode) {
                Surface(
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color(0x9923201C)
                    },
                    shape = CircleShape,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .size(22.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (selected) {
                                Icons.Rounded.CheckCircle
                            } else {
                                Icons.Rounded.RadioButtonUnchecked
                            },
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = book.title,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Medium,
                lineHeight = 18.sp
            ),
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            minLines = 2
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LinearProgressIndicator(
                progress = { book.progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .weight(1f)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                gapSize = 0.dp,
                drawStopIndicator = {}
            )
            Text(
                text = formatProgressLabel(book.progress),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookListItem(
    book: BookEntity,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (selectionMode && selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 0.5.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = if (selectionMode && selected) 1.5.dp else 0.5.dp,
                color = if (selectionMode && selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                },
                shape = RoundedCornerShape(12.dp)
            )
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onMoreClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BookCoverArt(
                book = book,
                compact = true,
                modifier = Modifier
                    .width(56.dp)
                    .aspectRatio(0.70f)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = book.author.ifBlank { stringResource(R.string.book_unknown_author) },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = book.format,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.4.sp,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LinearProgressIndicator(
                        progress = { book.progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        gapSize = 0.dp,
                        drawStopIndicator = {}
                    )
                    Text(
                        text = formatProgressLabel(book.progress),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (selectionMode) {
                Icon(
                    imageVector = if (selected) {
                        Icons.Rounded.CheckCircle
                    } else {
                        Icons.Rounded.RadioButtonUnchecked
                    },
                    contentDescription = null,
                    tint = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 8.dp).size(24.dp)
                )
            } else {
                IconButton(onClick = onMoreClick) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.action_more),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun formatProgressLabel(progress: Float): String {
    return when {
        progress <= 0.001f -> stringResource(R.string.book_unread)
        progress >= 0.995f -> stringResource(R.string.book_finished)
        else -> "${(progress * 100f).toInt()}%"
    }
}
