package com.telefam.company.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.telefam.company.android.local.PendingUploadEntity
import com.telefam.company.android.local.UploadQueueStatus
import com.telefam.company.android.media.MediaKindSpec
import com.telefam.company.android.media.NormalizedCropRect
import com.telefam.company.android.network.CountryCatalog
import com.telefam.company.android.security.CachedUserProfile
import com.telefam.company.app.R
import com.telefam.company.app.ui.icons.TelefamIcons
import com.telefam.company.app.ui.theme.LocalTelefamTokens
import kotlinx.coroutines.delay

enum class ProfileFeedTab {
    POSTS,
    REPOSTS,
    LOCKED,
    SAVED
}

private data class PendingCropTarget(
    val uri: Uri,
    val kind: MediaKindSpec,
    val slotIndex: Int?
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelefamOwnerProfileScreen(
    user: CachedUserProfile,
    isOfflineCached: Boolean,
    pendingUploads: List<PendingUploadEntity>,
    resolveMediaUrl: (String?) -> String?,
    onEditProfileClick: () -> Unit,
    onOpenComingSoon: (String) -> Unit,
    onAvatarCropped: (Uri, NormalizedCropRect) -> Unit,
    onBackgroundCropped: (Uri, NormalizedCropRect, Int?) -> Unit,
    onDeleteBackgroundSlot: (Int) -> Unit,
    onRetryUploads: () -> Unit,
    onDismissUploadError: (String) -> Unit,
    onLogoutClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTelefamTokens.current
    val context = LocalContext.current

    var activeFeedTab by remember { mutableStateOf(ProfileFeedTab.POSTS) }
    var showBackgroundManager by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var targetBackgroundSlot by remember { mutableStateOf<Int?>(null) }
    var cropTarget by remember { mutableStateOf<PendingCropTarget?>(null) }

    // Crossfade up to 5 background photos every 5 seconds
    val backgrounds = user.backgroundUrls.take(5)
    var activeBgIndex by remember(backgrounds.size) { mutableIntStateOf(0) }
    LaunchedEffect(backgrounds) {
        if (backgrounds.size > 1) {
            while (true) {
                delay(5000L)
                activeBgIndex = (activeBgIndex + 1) % backgrounds.size
            }
        } else {
            activeBgIndex = 0
        }
    }

    // Zero-permission Photo Picker for Avatar
    val avatarPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            cropTarget = PendingCropTarget(uri = uri, kind = MediaKindSpec.AVATAR, slotIndex = null)
        }
    }

    // Zero-permission Photo Picker for Background (up to 5)
    val backgroundPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            cropTarget = PendingCropTarget(uri = uri, kind = MediaKindSpec.BACKGROUND, slotIndex = targetBackgroundSlot)
        }
    }

    val surfaceColor = MaterialTheme.colorScheme.background
    val countryOption = CountryCatalog.byIso(user.countryIso)

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(surfaceColor)
            .testTag("owner_profile_screen"),
        horizontalAlignment = Alignment.CenterHorizontally,
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        item(key = "hero_cover_and_avatar") {
            Box(
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxWidth()
            ) {
                // Hero Cover Banner (236dp height) with 5-second crossfade + curved bottom wave cutout
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(236.dp)
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF4A0A12), Color(0xFF8C0D19), Color(0xFF1F1D26))
                            )
                        )
                ) {
                    if (backgrounds.isNotEmpty()) {
                        val safeIdx = activeBgIndex.coerceIn(0, backgrounds.lastIndex)
                        Crossfade(
                            targetState = backgrounds[safeIdx],
                            animationSpec = tween(durationMillis = 700),
                            label = "bg_crossfade"
                        ) { bgItem ->
                            AsyncImage(
                                model = resolveMediaUrl(bgItem),
                                contentDescription = stringResource(R.string.profile_change_bg),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    // Top crimson wave accent ribbon matching reference screenshot
                    Canvas(modifier = Modifier.fillMaxWidth().height(72.dp)) {
                        val w = size.width
                        val h = size.height
                        val wave = Path().apply {
                            moveTo(0f, 0f)
                            lineTo(w, 0f)
                            lineTo(w, h * 0.42f)
                            cubicTo(w * 0.68f, h * 0.14f, w * 0.40f, h * 0.92f, 0f, h * 0.56f)
                            close()
                        }
                        drawPath(
                            path = wave,
                            brush = Brush.horizontalGradient(
                                listOf(Color(0xFFE50914), Color(0xFFC20010), Color(0xFFFF3040))
                            )
                        )
                    }

                    // Subtle status bar spacing for dots indicator when > 1 photo
                    if (backgrounds.size > 1) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .statusBarsPadding()
                                .padding(top = 8.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black.copy(alpha = 0.36f))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            backgrounds.indices.forEach { idx ->
                                Box(
                                    modifier = Modifier
                                        .size(width = if (idx == activeBgIndex) 14.dp else 6.dp, height = 6.dp)
                                        .clip(CircleShape)
                                        .background(if (idx == activeBgIndex) Color.White else Color.White.copy(alpha = 0.45f))
                                )
                            }
                        }
                    }

                    // Bottom curved surface cutout matching screenshot
                    Canvas(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(54.dp)
                    ) {
                        val w = size.width
                        val h = size.height
                        val cutout = Path().apply {
                            moveTo(0f, h * 0.46f)
                            cubicTo(w * 0.28f, h * 0.06f, w * 0.66f, h * 1.02f, w, h * 0.34f)
                            lineTo(w, h)
                            lineTo(0f, h)
                            close()
                        }
                        drawPath(path = cutout, color = surfaceColor)
                    }

                    // "Change Background" dark pill in bottom-right of banner
                    Surface(
                        onClick = { showBackgroundManager = true },
                        color = Color.Black.copy(alpha = 0.62f),
                        contentColor = Color.White,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 14.dp, bottom = 30.dp)
                            .testTag("change_background_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = TelefamIcons.Camera,
                                contentDescription = stringResource(R.string.cd_camera),
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.profile_change_bg),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                lineHeight = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                // Overlapping Avatar + Edit Profile + Settings Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 166.dp, start = 16.dp, end = 16.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Box(modifier = Modifier.size(116.dp)) {
                        Box(
                            modifier = Modifier
                                .size(112.dp)
                                .shadow(6.dp, CircleShape)
                                .clip(CircleShape)
                                .background(tokens.iconChipSurface)
                                .border(4.dp, surfaceColor, CircleShape)
                                .clickable {
                                    avatarPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                                .testTag("owner_avatar_image"),
                            contentAlignment = Alignment.Center
                        ) {
                            val resolvedAvatar = resolveMediaUrl(user.avatarUrl)
                            if (!resolvedAvatar.isNullOrBlank()) {
                                AsyncImage(
                                    model = resolvedAvatar,
                                    contentDescription = stringResource(R.string.nav_profile),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = TelefamIcons.User,
                                    contentDescription = stringResource(R.string.nav_profile),
                                    tint = tokens.subtleInk,
                                    modifier = Modifier.size(44.dp)
                                )
                            }
                        }

                        // Floating camera pill at bottom-right of avatar
                        Surface(
                            onClick = {
                                avatarPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 4.dp,
                            border = BorderStroke(1.dp, tokens.inputBorder),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(38.dp)
                                .testTag("change_avatar_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = TelefamIcons.Camera,
                                    contentDescription = stringResource(R.string.cd_camera),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    Row(
                        modifier = Modifier.padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onEditProfileClick,
                            shape = RoundedCornerShape(22.dp),
                            border = BorderStroke(1.dp, tokens.inputBorder),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("edit_profile_button")
                        ) {
                            Icon(
                                imageVector = TelefamIcons.Pencil,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.profile_edit),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1
                            )
                        }

                        OutlinedButton(
                            onClick = { showSettingsSheet = true },
                            shape = RoundedCornerShape(22.dp),
                            border = BorderStroke(1.dp, tokens.inputBorder),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("profile_settings_button")
                        ) {
                            Icon(
                                imageVector = TelefamIcons.Settings,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.profile_settings),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // Upload Progress & Room Queue Retry Strip
        if (pendingUploads.isNotEmpty()) {
            item(key = "upload_queue_status") {
                Column(
                    modifier = Modifier
                        .widthIn(max = 620.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    pendingUploads.forEach { task ->
                        UploadQueueStatusRow(
                            task = task,
                            onRetry = onRetryUploads,
                            onDismiss = { onDismissUploadError(task.taskId) }
                        )
                    }
                }
            }
        }

        // Identity Section (NO verification badge)
        item(key = "identity_section") {
            Column(
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = user.displayName,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("profile_display_name")
                    )
                    if (isOfflineCached) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = TelefamIcons.WifiOff,
                            contentDescription = stringResource(R.string.error_no_internet),
                            tint = tokens.subtleInk,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "@${user.handle}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.subtleInk,
                    modifier = Modifier.testTag("profile_username")
                )

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top
                ) {
                    if (user.bio.isNotBlank()) {
                        Text(
                            text = "“",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onBackground,
                            lineHeight = 24.sp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = buildString {
                                append(user.bio)
                                countryOption?.flagEmoji?.let {
                                    append(" ")
                                    append(it)
                                }
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f)
                        )
                    } else if (countryOption != null) {
                        Text(
                            text = "${countryOption.flagEmoji} ${countryOption.name}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.subtleInk
                        )
                    }
                }
            }
        }

        // Followers / Following (Coming Soon) + Share Profile button
        item(key = "stats_and_share") {
            Row(
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onOpenComingSoon("FOLLOWERS") }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .testTag("profile_followers_coming_soon")
                    ) {
                        Text(
                            text = stringResource(R.string.coming_soon),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = stringResource(R.string.profile_followers),
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.subtleInk
                        )
                    }

                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(28.dp)
                            .background(tokens.dividerLine)
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onOpenComingSoon("FOLLOWING") }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .testTag("profile_following_coming_soon")
                    ) {
                        Text(
                            text = stringResource(R.string.coming_soon),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = stringResource(R.string.profile_following),
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.subtleInk
                        )
                    }
                }

                Button(
                    onClick = {
                        val shareText = "${user.displayName} (@${user.handle}) — https://telefam.company/@${user.handle}"
                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, shareText)
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(sendIntent, user.displayName))
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.crimsonPrimary,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(24.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("share_profile_button")
                ) {
                    Icon(
                        imageVector = TelefamIcons.Share2,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.profile_share),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Filter Chips Row (Posts, Reposts, Locked, Saved)
        item(key = "profile_filter_chips") {
            LazyRow(
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val chips = listOf(
                    Triple(ProfileFeedTab.POSTS, R.string.profile_tab_posts, TelefamIcons.LayoutGrid),
                    Triple(ProfileFeedTab.REPOSTS, R.string.profile_tab_reposts, TelefamIcons.Repeat2),
                    Triple(ProfileFeedTab.LOCKED, R.string.profile_tab_locked, TelefamIcons.Lock),
                    Triple(ProfileFeedTab.SAVED, R.string.profile_tab_saved, TelefamIcons.Bookmark)
                )
                items(chips.size, key = { chips[it].first.name }) { idx ->
                    val (tab, labelRes, icon) = chips[idx]
                    val selected = activeFeedTab == tab
                    Surface(
                        onClick = { activeFeedTab = tab },
                        shape = RoundedCornerShape(20.dp),
                        color = if (selected) tokens.crimsonPrimary else MaterialTheme.colorScheme.surface,
                        border = if (selected) null else BorderStroke(1.dp, tokens.inputBorder),
                        modifier = Modifier
                            .height(40.dp)
                            .testTag("profile_tab_${tab.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // 3-Column Coming Soon Posts Grid matching reference Image
        items(count = 2, key = { "coming_soon_grid_row_$it" }) { rowIdx ->
            Row(
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                repeat(3) { colIdx ->
                    val isVideoTile = (rowIdx + colIdx) % 2 == 0
                    val tileIcon: ImageVector = if (isVideoTile) TelefamIcons.Clapperboard else TelefamIcons.ImageIcon
                    Surface(
                        onClick = { onOpenComingSoon("PROFILE_POSTS_${activeFeedTab.name}") },
                        shape = RoundedCornerShape(14.dp),
                        color = tokens.iconChipSurface,
                        border = BorderStroke(1.dp, tokens.homeCardBorder),
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(0.95f)
                            .testTag("profile_coming_soon_tile_${rowIdx}_$colIdx")
                    ) {
                        Box(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                            Icon(
                                imageVector = tileIcon,
                                contentDescription = null,
                                tint = tokens.subtleInk,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(16.dp)
                            )
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    imageVector = TelefamIcons.Clock,
                                    contentDescription = stringResource(R.string.coming_soon),
                                    tint = tokens.crimsonPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.coming_soon),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.subtleInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Background Slots Manager Sheet (up to 5 photos)
    if (showBackgroundManager) {
        ModalBottomSheet(
            onDismissRequest = { showBackgroundManager = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp)
                    .padding(bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.profile_backgrounds_title, backgrounds.size),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )

                backgrounds.forEachIndexed { idx, bgPath ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = tokens.iconChipSurface,
                        border = BorderStroke(1.dp, tokens.inputBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AsyncImage(
                                model = resolveMediaUrl(bgPath),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 88.dp, height = 46.dp)
                                    .clip(RoundedCornerShape(10.dp))
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "#${idx + 1}",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = {
                                targetBackgroundSlot = idx
                                showBackgroundManager = false
                                backgroundPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            }) {
                                Icon(
                                    imageVector = TelefamIcons.Camera,
                                    contentDescription = stringResource(R.string.cd_camera),
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            IconButton(onClick = { onDeleteBackgroundSlot(idx) }) {
                                Icon(
                                    imageVector = TelefamIcons.Trash2,
                                    contentDescription = stringResource(R.string.cd_delete),
                                    tint = tokens.crimsonPrimary
                                )
                            }
                        }
                    }
                }

                if (backgrounds.size < 5) {
                    Button(
                        onClick = {
                            targetBackgroundSlot = null
                            showBackgroundManager = false
                            backgroundPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.crimsonPrimary,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("add_background_photo_button")
                    ) {
                        Icon(
                            imageVector = TelefamIcons.Plus,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.profile_add_photo),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }

    // Settings Coming Soon Sheet + Log Out action
    if (showSettingsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSettingsSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp)
                    .padding(bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(tokens.crimsonGlow),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = TelefamIcons.Settings,
                        contentDescription = stringResource(R.string.profile_settings),
                        tint = tokens.crimsonPrimary,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.profile_settings),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.coming_soon),
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.crimsonPrimary
                )
                Spacer(modifier = Modifier.height(18.dp))
                HorizontalDivider(color = tokens.dividerLine)
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = {
                        showSettingsSheet = false
                        onLogoutClick()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.crimsonPrimary,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("logout_button")
                ) {
                    Text(stringResource(R.string.logout_label), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }

    // Interactive Cropper Dialog
    val activeCrop = cropTarget
    if (activeCrop != null) {
        TelefamImageCropperDialog(
            sourceUri = activeCrop.uri,
            kind = activeCrop.kind,
            onDismiss = { cropTarget = null },
            onConfirmCrop = { rect ->
                cropTarget = null
                if (activeCrop.kind == MediaKindSpec.AVATAR) {
                    onAvatarCropped(activeCrop.uri, rect)
                } else {
                    onBackgroundCropped(activeCrop.uri, rect, activeCrop.slotIndex)
                }
            }
        )
    }
}

@Composable
private fun UploadQueueStatusRow(
    task: PendingUploadEntity,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalTelefamTokens.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = tokens.iconChipSurface,
        border = BorderStroke(
            width = 1.dp,
            color = if (task.status == UploadQueueStatus.FAILED) tokens.crimsonPrimary else tokens.inputBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("upload_queue_row_${task.taskType.lowercase()}")
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = when (task.status) {
                        UploadQueueStatus.FAILED -> TelefamIcons.AlertCircle
                        UploadQueueStatus.UPLOADING -> TelefamIcons.Camera
                        else -> TelefamIcons.Clock
                    },
                    contentDescription = null,
                    tint = if (task.status == UploadQueueStatus.FAILED) tokens.crimsonPrimary else tokens.subtleInk,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when (task.status) {
                        UploadQueueStatus.UPLOADING -> stringResource(R.string.upload_uploading, task.progressPercent)
                        UploadQueueStatus.FAILED -> task.lastErrorMessage ?: stringResource(R.string.error_generic)
                        else -> stringResource(R.string.upload_queued)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (task.status == UploadQueueStatus.FAILED) {
                    TextButton(onClick = onRetry, modifier = Modifier.testTag("upload_retry_button")) {
                        Text(stringResource(R.string.upload_retry), color = tokens.crimsonPrimary)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = TelefamIcons.X,
                            contentDescription = stringResource(R.string.cd_close),
                            tint = tokens.subtleInk,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            if (task.status == UploadQueueStatus.UPLOADING) {
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { (task.progressPercent / 100f).coerceIn(0f, 1f) },
                    color = tokens.crimsonPrimary,
                    trackColor = tokens.dividerLine,
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp))
                )
            }
        }
    }
}
