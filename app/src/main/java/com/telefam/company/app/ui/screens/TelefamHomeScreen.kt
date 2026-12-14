package com.telefam.company.app.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.telefam.company.android.local.PendingUploadEntity
import com.telefam.company.android.media.NormalizedCropRect
import com.telefam.company.android.security.CachedUserProfile
import com.telefam.company.app.R
import com.telefam.company.app.ui.icons.TelefamIcons
import com.telefam.company.app.ui.icons.TelefamLogoBadge3D
import com.telefam.company.app.ui.icons.VerifiedCrimsonBadge
import com.telefam.company.app.ui.theme.LocalTelefamTokens
import com.telefam.company.app.viewmodel.TelefamNavTab
import com.telefam.company.app.viewmodel.TelefamUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelefamHomeScreen(
    user: CachedUserProfile,
    isOfflineCached: Boolean,
    pendingUploads: List<PendingUploadEntity> = emptyList(),
    resolveMediaUrl: (String?) -> String? = { it },
    uiState: TelefamUiState,
    widthSizeClass: WindowWidthSizeClass,
    onNavTabSelected: (TelefamNavTab) -> Unit,
    onFeatureClick: (String) -> Unit,
    onDismissSheet: () -> Unit,
    onEditProfileClick: () -> Unit = {},
    onAvatarCropped: (Uri, NormalizedCropRect) -> Unit = { _, _ -> },
    onBackgroundCropped: (Uri, NormalizedCropRect, Int?) -> Unit = { _, _, _ -> },
    onDeleteBackgroundSlot: (Int) -> Unit = {},
    onRetryUploads: () -> Unit = {},
    onDismissUploadError: (String) -> Unit = {},
    onContactsClick: () -> Unit = { onFeatureClick("CONTACTS") },
    onLogoutClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTelefamTokens.current
    val useNavigationRail = widthSizeClass != WindowWidthSizeClass.Compact

    if (uiState.activeNavTab == TelefamNavTab.PROFILE) {
        BackHandler {
            onNavTabSelected(TelefamNavTab.HOME)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = tokens.homeBackground,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (!useNavigationRail) {
                TelefamBottomNavBar(
                    activeTab = uiState.activeNavTab,
                    user = user,
                    resolveMediaUrl = resolveMediaUrl,
                    onTabSelected = onNavTabSelected
                )
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (useNavigationRail) {
                TelefamNavigationRail(
                    activeTab = uiState.activeNavTab,
                    user = user,
                    resolveMediaUrl = resolveMediaUrl,
                    onTabSelected = onNavTabSelected
                )
            }

            if (uiState.activeNavTab == TelefamNavTab.PROFILE) {
                TelefamOwnerProfileScreen(
                    user = user,
                    isOfflineCached = isOfflineCached,
                    pendingUploads = pendingUploads,
                    resolveMediaUrl = resolveMediaUrl,
                    onEditProfileClick = onEditProfileClick,
                    onOpenComingSoon = onFeatureClick,
                    onAvatarCropped = onAvatarCropped,
                    onBackgroundCropped = onBackgroundCropped,
                    onDeleteBackgroundSlot = onDeleteBackgroundSlot,
                    onRetryUploads = onRetryUploads,
                    onDismissUploadError = onDismissUploadError,
                    onLogoutClick = onLogoutClick,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .statusBarsPadding(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    TelefamHomeTopBar(
                        isOfflineCached = isOfflineCached,
                        onSearchClick = { onFeatureClick("SEARCH") },
                        onNotificationsClick = { onFeatureClick("NOTIFICATIONS") },
                        onContactsClick = onContactsClick,
                        modifier = Modifier.widthIn(max = 620.dp)
                    )

                    LazyColumn(
                        modifier = Modifier
                            .widthIn(max = 620.dp)
                            .fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(key = "stories_strip") {
                            TelefamStoriesStrip(
                                onAddStoryClick = { onFeatureClick("ADD_STORY") },
                                onStoryClick = { onFeatureClick("STORIES") }
                            )
                        }

                        items(count = 3, key = { "coming_soon_post_$it" }) {
                            TelefamComingSoonPostCard(
                                onCardClick = { onFeatureClick("POSTS") }
                            )
                        }
                    }
                }
            }
        }
    }

    val sheetKey = uiState.comingSoonSheetFeature
    if (sheetKey != null) {
        ModalBottomSheet(
            onDismissRequest = onDismissSheet,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            ComingSoonModalContent(featureKey = sheetKey)
        }
    }
}

@Composable
private fun TelefamHomeTopBar(
    isOfflineCached: Boolean,
    onSearchClick: () -> Unit,
    onNotificationsClick: () -> Unit,
    onContactsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTelefamTokens.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TelefamLogoBadge3D(size = 38.dp, cornerRadius = 11.dp)
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.Bold)) {
                    append(stringResource(R.string.brand_tele))
                }
                withStyle(SpanStyle(color = tokens.crimsonPrimary, fontWeight = FontWeight.Bold)) {
                    append(stringResource(R.string.brand_fam))
                }
            },
            style = MaterialTheme.typography.headlineSmall,
            fontSize = 23.sp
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

        Spacer(modifier = Modifier.weight(1f))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TopBarCircleIcon(
                icon = TelefamIcons.Search,
                contentDescription = stringResource(R.string.cd_search),
                showBadge = false,
                onClick = onSearchClick,
                modifier = Modifier.testTag("home_top_search")
            )
            TopBarCircleIcon(
                icon = TelefamIcons.Bell,
                contentDescription = stringResource(R.string.cd_notifications),
                showBadge = true,
                onClick = onNotificationsClick,
                modifier = Modifier.testTag("home_top_notifications")
            )
            TopBarCircleIcon(
                icon = TelefamIcons.Users,
                contentDescription = stringResource(R.string.cd_contacts),
                showBadge = false,
                onClick = onContactsClick,
                modifier = Modifier.testTag("home_top_contacts")
            )
        }
    }
}

@Composable
private fun TopBarCircleIcon(
    icon: ImageVector,
    contentDescription: String,
    showBadge: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTelefamTokens.current
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(tokens.iconChipSurface)
                .border(1.dp, tokens.homeCardBorder, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(20.dp)
            )
        }
        if (showBadge) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-6).dp, y = 6.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(tokens.crimsonPrimary)
            )
        }
    }
}

@Composable
private fun TelefamStoriesStrip(
    onAddStoryClick: () -> Unit,
    onStoryClick: () -> Unit
) {
    val tokens = LocalTelefamTokens.current
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "add_story_card") {
            Surface(
                modifier = Modifier
                    .width(92.dp)
                    .height(142.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(onClick = onAddStoryClick)
                    .testTag("add_story_card"),
                shape = RoundedCornerShape(16.dp),
                color = tokens.homeCard,
                border = BorderStroke(1.dp, tokens.homeCardBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(tokens.crimsonPrimary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = TelefamIcons.Plus,
                            contentDescription = stringResource(R.string.coming_soon),
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.add_story),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        lineHeight = 16.sp
                    )
                }
            }
        }

        items(count = 4, key = { "story_coming_soon_$it" }) {
            Surface(
                modifier = Modifier
                    .width(92.dp)
                    .height(142.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(onClick = onStoryClick),
                shape = RoundedCornerShape(16.dp),
                color = tokens.homeCard,
                border = BorderStroke(1.dp, tokens.homeCardBorder)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    tokens.crimsonPrimary.copy(alpha = 0.14f),
                                    tokens.homeCard
                                )
                            )
                        )
                        .padding(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 4.dp)
                            .size(42.dp)
                            .clip(CircleShape)
                            .border(2.dp, tokens.crimsonPrimary, CircleShape)
                            .background(tokens.iconChipSurface),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = TelefamIcons.Clock,
                            contentDescription = stringResource(R.string.coming_soon),
                            tint = tokens.crimsonPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Text(
                        text = stringResource(R.string.coming_soon),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.subtleInk,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun TelefamComingSoonPostCard(
    onCardClick: () -> Unit
) {
    val tokens = LocalTelefamTokens.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onCardClick),
        shape = RoundedCornerShape(18.dp),
        color = tokens.homeCard,
        border = BorderStroke(1.dp, tokens.homeCardBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(tokens.iconChipSurface),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = TelefamIcons.User,
                        contentDescription = null,
                        tint = tokens.subtleInk,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        VerifiedCrimsonBadge(size = 15.dp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.coming_soon),
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.subtleInk
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Icon(
                            imageVector = TelefamIcons.Globe,
                            contentDescription = null,
                            tint = tokens.subtleInk,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
                IconButton(onClick = onCardClick) {
                    Icon(
                        imageVector = TelefamIcons.MoreVertical,
                        contentDescription = stringResource(R.string.coming_soon),
                        tint = tokens.subtleInk,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(tokens.iconChipSurface),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = TelefamIcons.Clock,
                        contentDescription = stringResource(R.string.coming_soon),
                        tint = tokens.crimsonPrimary,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.coming_soon),
                        style = MaterialTheme.typography.labelLarge,
                        color = tokens.subtleInk
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PostActionIcon(TelefamIcons.Heart, onCardClick)
                PostActionIcon(TelefamIcons.MessageCircle, onCardClick)
                PostActionIcon(TelefamIcons.Share2, onCardClick)
                PostActionIcon(TelefamIcons.Bookmark, onCardClick)
            }
        }
    }
}

@Composable
private fun PostActionIcon(
    icon: ImageVector,
    onClick: () -> Unit
) {
    val tokens = LocalTelefamTokens.current
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(8.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = stringResource(R.string.coming_soon),
            tint = tokens.subtleInk,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun TelefamBottomNavBar(
    activeTab: TelefamNavTab,
    user: CachedUserProfile,
    resolveMediaUrl: (String?) -> String?,
    onTabSelected: (TelefamNavTab) -> Unit
) {
    val tokens = LocalTelefamTokens.current
    val resolvedAvatar = resolveMediaUrl(user.avatarUrl)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = tokens.navBarSurface,
        border = BorderStroke(0.5.dp, tokens.navBarBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .height(68.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            BottomNavSlot(
                label = stringResource(R.string.nav_home),
                icon = TelefamIcons.Home,
                selected = activeTab == TelefamNavTab.HOME,
                onClick = { onTabSelected(TelefamNavTab.HOME) },
                modifier = Modifier.testTag("nav_home")
            )
            BottomNavSlot(
                label = stringResource(R.string.nav_reels),
                icon = TelefamIcons.Clapperboard,
                selected = activeTab == TelefamNavTab.REELS,
                onClick = { onTabSelected(TelefamNavTab.REELS) },
                modifier = Modifier.testTag("nav_reels")
            )

            // Elevated center red '+' Post button
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onTabSelected(TelefamNavTab.POST) }
                    .padding(horizontal = 6.dp)
                    .testTag("nav_post")
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .shadow(8.dp, CircleShape, ambientColor = tokens.crimsonPrimary, spotColor = tokens.crimsonPrimary)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(listOf(tokens.crimsonPrimary, tokens.crimsonDeep))
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = TelefamIcons.Plus,
                        contentDescription = stringResource(R.string.nav_post),
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.nav_post),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (activeTab == TelefamNavTab.POST) tokens.crimsonPrimary else tokens.subtleInk
                )
            }

            BottomNavSlot(
                label = stringResource(R.string.nav_chats),
                icon = TelefamIcons.MessageCircle,
                selected = activeTab == TelefamNavTab.CHATS,
                onClick = { onTabSelected(TelefamNavTab.CHATS) },
                modifier = Modifier.testTag("nav_chats")
            )

            // Profile slot renders the user's real profile picture
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onTabSelected(TelefamNavTab.PROFILE) }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("nav_profile")
            ) {
                Box {
                    if (!resolvedAvatar.isNullOrBlank()) {
                        AsyncImage(
                            model = resolvedAvatar,
                            contentDescription = stringResource(R.string.nav_profile),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .border(
                                    width = if (activeTab == TelefamNavTab.PROFILE) 2.dp else 1.5.dp,
                                    color = tokens.crimsonPrimary,
                                    shape = CircleShape
                                )
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(tokens.iconChipSurface)
                                .border(
                                    width = if (activeTab == TelefamNavTab.PROFILE) 2.dp else 1.5.dp,
                                    color = tokens.crimsonPrimary,
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = TelefamIcons.User,
                                contentDescription = stringResource(R.string.nav_profile),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(tokens.crimsonPrimary)
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = stringResource(R.string.nav_profile),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (activeTab == TelefamNavTab.PROFILE) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (activeTab == TelefamNavTab.PROFILE) tokens.crimsonPrimary else tokens.subtleInk
                )
            }
        }
    }
}

@Composable
private fun BottomNavSlot(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTelefamTokens.current
    val tint = if (selected) tokens.crimsonPrimary else tokens.subtleInk
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = tint
        )
    }
}

@Composable
private fun TelefamNavigationRail(
    activeTab: TelefamNavTab,
    user: CachedUserProfile,
    resolveMediaUrl: (String?) -> String?,
    onTabSelected: (TelefamNavTab) -> Unit
) {
    val tokens = LocalTelefamTokens.current
    val resolvedAvatar = resolveMediaUrl(user.avatarUrl)

    NavigationRail(
        containerColor = tokens.navBarSurface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        val items = listOf(
            Triple(TelefamNavTab.HOME, TelefamIcons.Home, R.string.nav_home),
            Triple(TelefamNavTab.REELS, TelefamIcons.Clapperboard, R.string.nav_reels),
            Triple(TelefamNavTab.POST, TelefamIcons.Plus, R.string.nav_post),
            Triple(TelefamNavTab.CHATS, TelefamIcons.MessageCircle, R.string.nav_chats),
            Triple(TelefamNavTab.PROFILE, TelefamIcons.User, R.string.nav_profile)
        )
        items.forEach { (tab, icon, labelRes) ->
            NavigationRailItem(
                selected = activeTab == tab,
                onClick = { onTabSelected(tab) },
                icon = {
                    if (tab == TelefamNavTab.PROFILE && !resolvedAvatar.isNullOrBlank()) {
                        AsyncImage(
                            model = resolvedAvatar,
                            contentDescription = stringResource(labelRes),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .border(1.5.dp, tokens.crimsonPrimary, CircleShape)
                        )
                    } else {
                        Icon(
                            imageVector = icon,
                            contentDescription = stringResource(labelRes),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                },
                label = { Text(stringResource(labelRes), style = MaterialTheme.typography.labelSmall) },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = tokens.crimsonPrimary,
                    selectedTextColor = tokens.crimsonPrimary,
                    indicatorColor = tokens.crimsonGlow,
                    unselectedIconColor = tokens.subtleInk,
                    unselectedTextColor = tokens.subtleInk
                )
            )
        }
    }
}

@Composable
internal fun ComingSoonModalContent(
    featureKey: String
) {
    val tokens = LocalTelefamTokens.current
    val (title, icon) = when (featureKey) {
        "REELS" -> stringResource(R.string.nav_reels) to TelefamIcons.Clapperboard
        "POST" -> stringResource(R.string.nav_post) to TelefamIcons.Plus
        "CHATS" -> stringResource(R.string.nav_chats) to TelefamIcons.MessageCircle
        "SEARCH" -> stringResource(R.string.cd_search) to TelefamIcons.Search
        "NOTIFICATIONS" -> stringResource(R.string.cd_notifications) to TelefamIcons.Bell
        "CONTACTS" -> stringResource(R.string.cd_contacts) to TelefamIcons.Users
        "GROUPS" -> stringResource(R.string.contacts_tab_groups) to TelefamIcons.Users
        "CHANNELS" -> stringResource(R.string.contacts_tab_channels) to TelefamIcons.Send
        "FOLLOWERS" -> stringResource(R.string.profile_followers) to TelefamIcons.Users
        "FOLLOWING" -> stringResource(R.string.profile_following) to TelefamIcons.Users
        else -> stringResource(R.string.profile_tab_posts) to TelefamIcons.Clock
    }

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
                imageVector = icon,
                contentDescription = title,
                tint = tokens.crimsonPrimary,
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.coming_soon),
            style = MaterialTheme.typography.labelLarge,
            color = tokens.crimsonPrimary
        )
    }
}
