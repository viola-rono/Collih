package com.telefam.company.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.telefam.company.android.network.ContactDirectoryItem
import com.telefam.company.android.network.ContactRelationshipState
import com.telefam.company.android.network.ContactSortOption
import com.telefam.company.android.network.ContactTabFilter
import com.telefam.company.android.network.CountryDirectoryOption
import com.telefam.company.app.R
import com.telefam.company.app.ui.icons.TelefamIcons
import com.telefam.company.app.ui.theme.LocalTelefamTokens
import com.telefam.company.app.viewmodel.ContactsUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TelefamContactsScreen(
    contactsState: ContactsUiState,
    resolveMediaUrl: (String?) -> String?,
    onBackClick: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onTabSelected: (ContactTabFilter) -> Unit,
    onComingSoonTabClick: (String) -> Unit,
    onDismissComingSoon: () -> Unit,
    onSearchChanged: (String) -> Unit,
    onFiltersApplied: (String?, ContactRelationshipState?) -> Unit,
    onSortSelected: (ContactSortOption) -> Unit,
    onFollowToggle: (String) -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBackClick)

    val tokens = LocalTelefamTokens.current
    val listState = rememberLazyListState()
    var showFilterSheet by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }

    val shouldLoadMore by remember(
        contactsState.items.size,
        contactsState.hasMore,
        contactsState.isLoadingMore
    ) {
        derivedStateOf {
            val total = contactsState.items.size
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            contactsState.hasMore && !contactsState.isLoadingMore && total > 0 && lastVisible >= total - 4
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            onLoadMore()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = tokens.homeBackground,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxSize()
            ) {
                // Minimal Back navigation header without noisy subtitles
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBackClick,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("contacts_back_button")
                    ) {
                        Icon(
                            imageVector = TelefamIcons.ArrowLeft,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.cd_contacts),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                // Category tabs matching reference strip
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item(key = "tab_all") {
                        ContactCategoryTile(
                            label = stringResource(R.string.contacts_tab_all),
                            icon = TelefamIcons.Users,
                            selected = contactsState.activeTab == ContactTabFilter.ALL,
                            onClick = { onTabSelected(ContactTabFilter.ALL) },
                            modifier = Modifier.testTag("contacts_tab_all")
                        )
                    }
                    item(key = "tab_followers") {
                        ContactCategoryTile(
                            label = stringResource(R.string.contacts_tab_followers),
                            icon = TelefamIcons.Star,
                            selected = contactsState.activeTab == ContactTabFilter.FOLLOWERS,
                            onClick = { onTabSelected(ContactTabFilter.FOLLOWERS) },
                            modifier = Modifier.testTag("contacts_tab_followers")
                        )
                    }
                    item(key = "tab_following") {
                        ContactCategoryTile(
                            label = stringResource(R.string.contacts_tab_following),
                            icon = TelefamIcons.UserPlus,
                            selected = contactsState.activeTab == ContactTabFilter.FOLLOWING,
                            onClick = { onTabSelected(ContactTabFilter.FOLLOWING) },
                            modifier = Modifier.testTag("contacts_tab_following")
                        )
                    }
                    item(key = "tab_groups") {
                        ContactCategoryTile(
                            label = stringResource(R.string.contacts_tab_groups),
                            icon = TelefamIcons.Users,
                            selected = false,
                            onClick = { onComingSoonTabClick("GROUPS") },
                            modifier = Modifier.testTag("contacts_tab_groups")
                        )
                    }
                    item(key = "tab_channels") {
                        ContactCategoryTile(
                            label = stringResource(R.string.contacts_tab_channels),
                            icon = TelefamIcons.Send,
                            selected = false,
                            onClick = { onComingSoonTabClick("CHANNELS") },
                            modifier = Modifier.testTag("contacts_tab_channels")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Search bar pill + Circular Filter icon button
                val hasActiveFilters = contactsState.selectedCountryIso != null ||
                    contactsState.selectedRelationship != null
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = tokens.inputSurface,
                        border = BorderStroke(1.dp, tokens.homeCardBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = TelefamIcons.Search,
                                contentDescription = null,
                                tint = tokens.subtleInk,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (contactsState.searchQuery.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.contacts_search_hint),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = tokens.subtleInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = contactsState.searchQuery,
                                    onValueChange = onSearchChanged,
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(tokens.crimsonPrimary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("contacts_search_input")
                                )
                            }
                            if (contactsState.searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { onSearchChanged("") },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = TelefamIcons.X,
                                        contentDescription = stringResource(R.string.cd_close),
                                        tint = tokens.subtleInk,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(tokens.inputSurface)
                            .border(
                                width = 1.dp,
                                color = if (hasActiveFilters) tokens.crimsonPrimary else tokens.homeCardBorder,
                                shape = CircleShape
                            )
                            .clickable { showFilterSheet = true }
                            .testTag("contacts_filter_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = TelefamIcons.SlidersHorizontal,
                            contentDescription = stringResource(R.string.cd_filter),
                            tint = if (hasActiveFilters) tokens.crimsonPrimary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                        if (hasActiveFilters) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = (-9).dp, y = 9.dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(tokens.crimsonPrimary)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Split Row: Discover People + Sort by: <Option> v
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.contacts_discover_people),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 18.sp,
                        color = MaterialTheme.colorScheme.onBackground
                    )

                    Box {
                        val sortLabel = sortOptionLabel(contactsState.sortOption)
                        Row(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showSortMenu = true }
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                .testTag("contacts_sort_button"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${stringResource(R.string.contacts_sort_prefix)} $sortLabel",
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.subtleInk
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = TelefamIcons.ChevronDown,
                                contentDescription = stringResource(R.string.cd_sort),
                                tint = tokens.subtleInk,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            ContactSortOption.entries.forEach { option ->
                                val selected = option == contactsState.sortOption
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = sortOptionLabel(option),
                                            color = if (selected) tokens.crimsonPrimary else MaterialTheme.colorScheme.onSurface,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                    },
                                    trailingIcon = if (selected) {
                                        {
                                            Icon(
                                                imageVector = TelefamIcons.Check,
                                                contentDescription = null,
                                                tint = tokens.crimsonPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        showSortMenu = false
                                        onSortSelected(option)
                                    },
                                    modifier = Modifier.testTag("contacts_sort_${option.name.lowercase()}")
                                )
                            }
                        }
                    }
                }

                // Offline indicator banner when showing cached contacts while unreachable
                if (contactsState.isOfflineUnreachable && contactsState.items.isNotEmpty()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .testTag("contacts_offline_banner"),
                        shape = RoundedCornerShape(12.dp),
                        color = tokens.iconChipSurface,
                        border = BorderStroke(1.dp, tokens.homeCardBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = TelefamIcons.WifiOff,
                                    contentDescription = null,
                                    tint = tokens.subtleInk,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.error_no_internet),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = tokens.subtleInk
                                )
                            }
                            TextButton(onClick = onRefresh) {
                                Text(
                                    text = stringResource(R.string.contacts_retry),
                                    color = tokens.crimsonPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                // Error / Follow 429 rate-limit banner
                val errorText = contactsState.errorBanner
                if (!errorText.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .testTag("contacts_error_banner"),
                        shape = RoundedCornerShape(12.dp),
                        color = tokens.crimsonGlow,
                        border = BorderStroke(1.dp, tokens.crimsonPrimary.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = TelefamIcons.AlertCircle,
                                contentDescription = null,
                                tint = tokens.crimsonPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = errorText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.crimsonPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = onDismissError,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = TelefamIcons.X,
                                    contentDescription = stringResource(R.string.cd_close),
                                    tint = tokens.crimsonPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                PullToRefreshBox(
                    isRefreshing = contactsState.isRefreshing,
                    onRefresh = onRefresh,
                    modifier = Modifier.weight(1f)
                ) {
                    when {
                        contactsState.isInitialLoading && contactsState.items.isEmpty() -> {
                            ContactsSkeletonList(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("contacts_skeleton_loading")
                            )
                        }
                        contactsState.items.isEmpty() && contactsState.isOfflineUnreachable -> {
                            ContactsEmptyStateCard(
                                icon = TelefamIcons.WifiOff,
                                message = stringResource(R.string.error_no_internet),
                                showRetry = true,
                                onRetry = onRefresh,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("contacts_offline_empty")
                            )
                        }
                        contactsState.items.isEmpty() -> {
                            ContactsEmptyStateCard(
                                icon = TelefamIcons.Users,
                                message = stringResource(R.string.contacts_empty),
                                showRetry = !contactsState.errorBanner.isNullOrBlank(),
                                onRetry = onRefresh,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("contacts_empty_state")
                            )
                        }
                        else -> {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("contacts_list"),
                                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
                            ) {
                                items(
                                    items = contactsState.items,
                                    key = { it.id }
                                ) { item ->
                                    ContactDirectoryRow(
                                        item = item,
                                        resolvedAvatarUrl = resolveMediaUrl(item.avatarUrl),
                                        isMutating = contactsState.pendingToggleIds.contains(item.id),
                                        onFollowToggle = { onFollowToggle(item.id) }
                                    )
                                }

                                if (contactsState.isLoadingMore) {
                                    item(key = "contacts_loading_more") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(16.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator(
                                                color = tokens.crimsonPrimary,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFilterSheet) {
        ContactsFilterBottomSheet(
            availableCountries = contactsState.availableCountries,
            initialCountryIso = contactsState.selectedCountryIso,
            initialRelationship = contactsState.selectedRelationship,
            onDismiss = { showFilterSheet = false },
            onApply = { countryIso, relationship ->
                showFilterSheet = false
                onFiltersApplied(countryIso, relationship)
            }
        )
    }

    val comingSoonKey = contactsState.comingSoonFeature
    if (comingSoonKey != null) {
        ModalBottomSheet(
            onDismissRequest = onDismissComingSoon,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            ComingSoonModalContent(featureKey = comingSoonKey)
        }
    }
}

@Composable
private fun ContactCategoryTile(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTelefamTokens.current
    val background = if (selected) tokens.crimsonPrimary else tokens.homeCard
    val borderColor = if (selected) tokens.crimsonPrimary else tokens.homeCardBorder
    val contentColor = if (selected) Color.White else MaterialTheme.colorScheme.onSurface

    Surface(
        modifier = modifier
            .defaultMinSize(minWidth = 76.dp, minHeight = 64.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = background,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ContactDirectoryRow(
    item: ContactDirectoryItem,
    resolvedAvatarUrl: String?,
    isMutating: Boolean,
    onFollowToggle: () -> Unit
) {
    val tokens = LocalTelefamTokens.current

    // Note: Row itself intentionally performs NO profile navigation yet.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("contact_row_${item.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ContactAvatarCircle(
            displayName = item.displayName,
            resolvedAvatarUrl = resolvedAvatarUrl
        )

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = item.displayName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.5.sp,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "@${item.handle}",
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 13.5.sp,
                color = tokens.subtleInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        ContactRelationshipActionButton(
            relationship = item.relationship,
            isMutating = isMutating,
            onClick = onFollowToggle,
            modifier = Modifier.testTag("contacts_follow_btn_${item.id}")
        )
    }
}

@Composable
private fun ContactAvatarCircle(
    displayName: String,
    resolvedAvatarUrl: String?
) {
    val tokens = LocalTelefamTokens.current
    val initial = displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "T"
    var imageFailed by remember(resolvedAvatarUrl) { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(listOf(tokens.crimsonPrimary, tokens.crimsonDeep))
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            color = Color.White
        )
        if (!resolvedAvatarUrl.isNullOrBlank() && !imageFailed) {
            AsyncImage(
                model = resolvedAvatarUrl,
                contentDescription = displayName,
                contentScale = ContentScale.Crop,
                onError = { imageFailed = true },
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
            )
        }
    }
}

@Composable
private fun ContactRelationshipActionButton(
    relationship: ContactRelationshipState,
    isMutating: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTelefamTokens.current
    val (label, icon, bgColor, fgColor, borderStroke) = when (relationship) {
        ContactRelationshipState.NONE -> FollowBtnVisual(
            label = stringResource(R.string.contacts_follow),
            icon = TelefamIcons.UserPlus,
            bgColor = tokens.crimsonPrimary,
            fgColor = Color.White,
            border = null
        )
        ContactRelationshipState.FOLLOW_BACK -> FollowBtnVisual(
            label = stringResource(R.string.contacts_follow_back),
            icon = TelefamIcons.UserPlus,
            bgColor = tokens.crimsonPrimary,
            fgColor = Color.White,
            border = null
        )
        ContactRelationshipState.FOLLOWING -> FollowBtnVisual(
            label = stringResource(R.string.contacts_following),
            icon = TelefamIcons.UserCheck,
            bgColor = tokens.homeCard,
            fgColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, tokens.homeCardBorder)
        )
        ContactRelationshipState.FRIENDS -> FollowBtnVisual(
            label = stringResource(R.string.contacts_friends),
            icon = TelefamIcons.UserCheck,
            bgColor = tokens.friendsGreen,
            fgColor = Color.White,
            border = null
        )
    }

    Surface(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(40.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = !isMutating, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = borderStroke
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = fgColor,
                maxLines = 1
            )
        }
    }
}

private data class FollowBtnVisual(
    val label: String,
    val icon: ImageVector,
    val bgColor: Color,
    val fgColor: Color,
    val border: BorderStroke?
)

@Composable
private fun ContactsSkeletonList(modifier: Modifier = Modifier) {
    val tokens = LocalTelefamTokens.current
    val transition = rememberInfiniteTransition(label = "contacts_skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "skeleton_alpha"
    )
    val shimmerColor = tokens.iconChipSurface.copy(alpha = alpha)

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        repeat(8) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(shimmerColor)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.48f)
                            .height(14.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(shimmerColor)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.32f)
                            .height(11.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(shimmerColor)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .width(104.dp)
                        .height(38.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(shimmerColor)
                )
            }
        }
    }
}

@Composable
private fun ContactsEmptyStateCard(
    icon: ImageVector,
    message: String,
    showRetry: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTelefamTokens.current
    Box(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(tokens.iconChipSurface),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = message,
                    tint = tokens.subtleInk,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (showRetry) {
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.crimsonPrimary,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text(
                        text = stringResource(R.string.contacts_retry),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ContactsFilterBottomSheet(
    availableCountries: List<CountryDirectoryOption>,
    initialCountryIso: String?,
    initialRelationship: ContactRelationshipState?,
    onDismiss: () -> Unit,
    onApply: (String?, ContactRelationshipState?) -> Unit
) {
    val tokens = LocalTelefamTokens.current
    var draftCountryIso by remember(initialCountryIso) { mutableStateOf(initialCountryIso) }
    var draftRelationship by remember(initialRelationship) { mutableStateOf(initialRelationship) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = stringResource(R.string.contacts_filter_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.contacts_filter_relationship),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val allRelLabel = stringResource(R.string.contacts_filter_all)
                RelationshipFilterChip(
                    label = allRelLabel,
                    selected = draftRelationship == null,
                    onClick = { draftRelationship = null }
                )
                ContactRelationshipState.entries.forEach { state ->
                    val label = when (state) {
                        ContactRelationshipState.NONE -> stringResource(R.string.contacts_follow)
                        ContactRelationshipState.FOLLOW_BACK -> stringResource(R.string.contacts_follow_back)
                        ContactRelationshipState.FOLLOWING -> stringResource(R.string.contacts_following)
                        ContactRelationshipState.FRIENDS -> stringResource(R.string.contacts_friends)
                    }
                    RelationshipFilterChip(
                        label = label,
                        selected = draftRelationship == state,
                        onClick = { draftRelationship = state }
                    )
                }
            }

            if (availableCountries.isNotEmpty()) {
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = stringResource(R.string.contacts_filter_country),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RelationshipFilterChip(
                        label = stringResource(R.string.contacts_filter_all),
                        selected = draftCountryIso == null,
                        onClick = { draftCountryIso = null }
                    )
                    availableCountries.forEach { country ->
                        RelationshipFilterChip(
                            label = country.name,
                            selected = draftCountryIso.equals(country.iso, ignoreCase = true),
                            onClick = { draftCountryIso = country.iso }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        draftCountryIso = null
                        draftRelationship = null
                        onApply(null, null)
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("contacts_filter_reset")
                ) {
                    Text(
                        text = stringResource(R.string.contacts_filter_reset),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Button(
                    onClick = { onApply(draftCountryIso, draftRelationship) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.crimsonPrimary,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("contacts_filter_apply")
                ) {
                    Text(
                        text = stringResource(R.string.contacts_filter_apply),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun RelationshipFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val tokens = LocalTelefamTokens.current
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = tokens.crimsonPrimary,
            selectedLabelColor = Color.White
        ),
        shape = RoundedCornerShape(12.dp)
    )
}

@Composable
private fun sortOptionLabel(option: ContactSortOption): String = when (option) {
    ContactSortOption.DEFAULT -> stringResource(R.string.contacts_sort_default)
    ContactSortOption.MUTUALS -> stringResource(R.string.contacts_sort_mutuals)
    ContactSortOption.COUNTRY -> stringResource(R.string.contacts_sort_country)
    ContactSortOption.NEWEST -> stringResource(R.string.contacts_sort_newest)
}
