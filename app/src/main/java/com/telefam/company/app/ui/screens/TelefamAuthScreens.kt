package com.telefam.company.app.ui.screens

import android.content.Context
import android.content.ContextWrapper
import android.util.Base64
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.telefam.company.android.network.CountryOption
import com.telefam.company.app.BuildConfig
import com.telefam.company.app.R
import com.telefam.company.app.ui.components.TelefamAuthBackdrop
import com.telefam.company.app.ui.components.TelefamBrandHeader
import com.telefam.company.app.ui.icons.GoogleGEmblem
import com.telefam.company.app.ui.icons.TelefamIcons
import com.telefam.company.app.ui.icons.TelefamShield3D
import com.telefam.company.app.ui.theme.LocalTelefamTokens
import com.telefam.company.app.viewmodel.AuthFeedbackType
import com.telefam.company.app.viewmodel.TelefamUiState
import kotlinx.coroutines.launch
import java.security.SecureRandom
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelefamPhoneAuthScreen(
    uiState: TelefamUiState,
    onCountrySelected: (CountryOption) -> Unit,
    onCountrySearchChanged: (String) -> Unit,
    onPhoneNumberChanged: (String) -> Unit,
    onSendOtpClick: () -> Unit,
    onGoogleSignInStarted: () -> Unit,
    onGoogleTokenReceived: (idToken: String, nonce: String) -> Unit,
    onGoogleSignInFailed: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTelefamTokens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var showCountrySheet by remember { mutableStateOf(false) }

    TelefamAuthBackdrop(showFlightTrail = true, modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(16.dp))
                TelefamBrandHeader()
                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = stringResource(R.string.auth_headline),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                    lineHeight = 23.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .width(46.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(50))
                        .background(tokens.crimsonPrimary)
                )

                Spacer(modifier = Modifier.height(18.dp))

                // Elevated Phone Auth Card matching Reference Image 1 (Left)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(
                            elevation = 16.dp,
                            shape = RoundedCornerShape(24.dp),
                            ambientColor = Color(0x1F000000),
                            spotColor = Color(0x1F000000)
                        ),
                    shape = RoundedCornerShape(24.dp),
                    color = tokens.authCard,
                    border = BorderStroke(1.dp, tokens.authCardBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 20.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(tokens.crimsonPrimary, tokens.crimsonDeep)
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = TelefamIcons.Phone,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = stringResource(R.string.auth_phone_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.auth_phone_subtitle),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontSize = 12.sp,
                                    color = tokens.subtleInk
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Country selector pill
                            Surface(
                                modifier = Modifier
                                    .height(52.dp)
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { showCountrySheet = true }
                                    .testTag("country_picker_button"),
                                shape = RoundedCornerShape(14.dp),
                                color = tokens.inputSurface,
                                border = BorderStroke(1.dp, tokens.inputBorder)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = uiState.selectedCountry.flagEmoji,
                                        fontSize = 19.sp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = uiState.selectedCountry.dialCode,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = TelefamIcons.ChevronDown,
                                        contentDescription = stringResource(R.string.cd_country_picker),
                                        tint = tokens.subtleInk,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            // Phone input box
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = tokens.inputSurface,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (uiState.phoneNumberInput.isNotEmpty() && uiState.isPhoneValid) {
                                        tokens.crimsonPrimary.copy(alpha = 0.55f)
                                    } else {
                                        tokens.inputBorder
                                    }
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = TelefamIcons.User,
                                        contentDescription = null,
                                        tint = tokens.subtleInk.copy(alpha = 0.7f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier.weight(1f),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        if (uiState.phoneNumberInput.isEmpty()) {
                                            Text(
                                                text = stringResource(R.string.auth_phone_hint),
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = tokens.subtleInk.copy(alpha = 0.75f)
                                            )
                                        }
                                        BasicTextField(
                                            value = uiState.phoneNumberInput,
                                            onValueChange = onPhoneNumberChanged,
                                            singleLine = true,
                                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                                color = MaterialTheme.colorScheme.onSurface,
                                                fontWeight = FontWeight.Medium
                                            ),
                                            cursorBrush = SolidColor(tokens.crimsonPrimary),
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = KeyboardType.Phone,
                                                imeAction = ImeAction.Done
                                            ),
                                            keyboardActions = KeyboardActions(
                                                onDone = {
                                                    focusManager.clearFocus()
                                                    if (uiState.isPhoneValid) onSendOtpClick()
                                                }
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("phone_input")
                                        )
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(visible = uiState.feedbackType != AuthFeedbackType.NONE) {
                            AuthFeedbackPill(
                                feedbackType = uiState.feedbackType,
                                rateLimitSeconds = uiState.rateLimitSeconds,
                                modifier = Modifier.padding(top = 12.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Crimson Gradient Send OTP CTA
                        val canSend = uiState.isPhoneValid &&
                            !uiState.isSendingOtp &&
                            !uiState.isGoogleSigningIn

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(RoundedCornerShape(26.dp))
                                .background(
                                    brush = if (canSend) {
                                        Brush.horizontalGradient(
                                            listOf(tokens.crimsonPrimary, tokens.crimsonDeep)
                                        )
                                    } else {
                                        Brush.horizontalGradient(
                                            listOf(
                                                tokens.crimsonPrimary.copy(alpha = 0.45f),
                                                tokens.crimsonDeep.copy(alpha = 0.45f)
                                            )
                                        )
                                    }
                                )
                                .clickable(enabled = canSend) {
                                    focusManager.clearFocus()
                                    onSendOtpClick()
                                }
                                .testTag("send_otp_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            if (uiState.isSendingOtp) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(22.dp)
                                )
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = stringResource(R.string.auth_send_otp),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(
                                        imageVector = TelefamIcons.Send,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // OR Divider
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(1.dp)
                                    .background(tokens.dividerLine)
                            )
                            Text(
                                text = stringResource(R.string.auth_or),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = tokens.subtleInk,
                                modifier = Modifier.padding(horizontal = 12.dp)
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(1.dp)
                                    .background(tokens.dividerLine)
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Continue with Google Outlined CTA
                        OutlinedButton(
                            onClick = {
                                if (uiState.isGoogleSigningIn || uiState.isSendingOtp) return@OutlinedButton
                                onGoogleSignInStarted()
                                scope.launch {
                                    val nonce = generateSecureRandomNonce()
                                    val webClientId = BuildConfig.GOOGLE_WEB_CLIENT_ID
                                    if (webClientId.isBlank()) {
                                        onGoogleSignInFailed()
                                        return@launch
                                    }
                                    runCatching {
                                        val credentialManager = CredentialManager.create(context)
                                        val googleOption = GetSignInWithGoogleOption.Builder(webClientId)
                                            .setNonce(nonce)
                                            .build()
                                        val request = GetCredentialRequest.Builder()
                                            .addCredentialOption(googleOption)
                                            .build()
                                        val result = credentialManager.getCredential(
                                            request = request,
                                            context = ContextWrapper(context)
                                        )
                                        val credential = result.credential
                                        if (credential is CustomCredential &&
                                            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                                        ) {
                                            val parsed = GoogleIdTokenCredential.createFrom(credential.data)
                                            onGoogleTokenReceived(parsed.idToken, nonce)
                                        } else {
                                            onGoogleSignInFailed()
                                        }
                                    }.onFailure {
                                        onGoogleSignInFailed()
                                    }
                                }
                            },
                            enabled = !uiState.isGoogleSigningIn && !uiState.isSendingOtp,
                            shape = RoundedCornerShape(26.dp),
                            border = BorderStroke(1.25.dp, tokens.crimsonPrimary.copy(alpha = 0.7f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = Color.Transparent,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("google_signin_button")
                        ) {
                            if (uiState.isGoogleSigningIn) {
                                CircularProgressIndicator(
                                    color = tokens.crimsonPrimary,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                GoogleGEmblem(size = 20.dp)
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.auth_google),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(76.dp))
            }
        }
    }

    if (showCountrySheet) {
        ModalBottomSheet(
            onDismissRequest = {
                showCountrySheet = false
                onCountrySearchChanged("")
            },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
            ) {
                OutlinedTextField(
                    value = uiState.countrySearchQuery,
                    onValueChange = onCountrySearchChanged,
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.country_search_hint)) },
                    leadingIcon = {
                        Icon(
                            imageVector = TelefamIcons.Search,
                            contentDescription = stringResource(R.string.cd_search),
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = tokens.crimsonPrimary,
                        unfocusedBorderColor = tokens.inputBorder
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("country_search_input")
                )
                Spacer(modifier = Modifier.height(12.dp))
                LazyColumn(modifier = Modifier.height(340.dp)) {
                    items(uiState.filteredCountries, key = { it.isoCode }) { country ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onCountrySelected(country)
                                    showCountrySheet = false
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = country.flagEmoji, fontSize = 20.sp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = country.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = country.dialCode,
                                style = MaterialTheme.typography.labelLarge,
                                color = tokens.crimsonPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TelefamOtpVerifyScreen(
    uiState: TelefamUiState,
    onOtpChanged: (String) -> Unit,
    onVerifyClick: () -> Unit,
    onResendClick: () -> Unit,
    onChangePhoneClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTelefamTokens.current
    val focusManager = LocalFocusManager.current
    val displayPhone = uiState.formattedE164.ifEmpty {
        "${uiState.selectedCountry.dialCode} ${uiState.phoneNumberInput}"
    }

    TelefamAuthBackdrop(showFlightTrail = false, modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(16.dp))
                TelefamBrandHeader()
                Spacer(modifier = Modifier.height(22.dp))

                Text(
                    text = stringResource(R.string.otp_sent_prefix),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = displayPhone,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.crimsonPrimary,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(22.dp))

                // 6 discrete rounded OTP boxes backed by single accessible BasicTextField
                BasicTextField(
                    value = uiState.otpCode,
                    onValueChange = { next ->
                        onOtpChanged(next)
                        if (next.filter { it.isDigit() }.length == 6) {
                            focusManager.clearFocus()
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            focusManager.clearFocus()
                            if (uiState.otpCode.length == 6) onVerifyClick()
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("otp_code_input"),
                    decorationBox = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                        ) {
                            repeat(6) { index ->
                                val char = uiState.otpCode.getOrNull(index)
                                val isActive = uiState.otpCode.length == index
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(54.dp)
                                        .shadow(
                                            elevation = 4.dp,
                                            shape = RoundedCornerShape(12.dp),
                                            ambientColor = Color(0x18000000),
                                            spotColor = Color(0x18000000)
                                        )
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(tokens.authCard)
                                        .border(
                                            width = if (isActive) 1.8.dp else 1.dp,
                                            color = if (isActive) tokens.crimsonPrimary else tokens.inputBorder,
                                            shape = RoundedCornerShape(12.dp)
                                        )
                                        .testTag("otp_box_$index"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (char != null) {
                                        Text(
                                            text = char.toString(),
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f))
                                        )
                                    }
                                }
                            }
                        }
                    }
                )

                AnimatedVisibility(visible = uiState.feedbackType != AuthFeedbackType.NONE) {
                    AuthFeedbackPill(
                        feedbackType = uiState.feedbackType,
                        rateLimitSeconds = uiState.rateLimitSeconds,
                        modifier = Modifier.padding(top = 14.dp)
                    )
                }

                Spacer(modifier = Modifier.height(22.dp))

                val canVerify = uiState.otpCode.length == 6 && !uiState.isVerifyingOtp
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(
                            brush = if (canVerify) {
                                Brush.horizontalGradient(listOf(tokens.crimsonPrimary, tokens.crimsonDeep))
                            } else {
                                Brush.horizontalGradient(
                                    listOf(
                                        tokens.crimsonPrimary.copy(alpha = 0.45f),
                                        tokens.crimsonDeep.copy(alpha = 0.45f)
                                    )
                                )
                            }
                        )
                        .clickable(enabled = canVerify) {
                            focusManager.clearFocus()
                            onVerifyClick()
                        }
                        .testTag("verify_otp_button"),
                    contentAlignment = Alignment.Center
                ) {
                    if (uiState.isVerifyingOtp) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(R.string.otp_verify),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = TelefamIcons.Check,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Resend countdown timer
                if (uiState.resendCountdownSeconds > 0L) {
                    val mins = uiState.resendCountdownSeconds / 60L
                    val secs = uiState.resendCountdownSeconds % 60L
                    val formattedTimer = String.format(Locale.US, "%02d:%02d", mins, secs)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.otp_resend_in),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = formattedTimer,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                            color = tokens.crimsonPrimary
                        )
                    }
                } else {
                    TextButton(
                        onClick = onResendClick,
                        enabled = !uiState.isSendingOtp,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("resend_otp_button")
                    ) {
                        Text(
                            text = stringResource(R.string.otp_resend_now),
                            style = MaterialTheme.typography.labelLarge,
                            color = tokens.crimsonPrimary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f).height(1.dp).background(tokens.dividerLine))
                    Text(
                        text = stringResource(R.string.auth_or),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.subtleInk,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    Box(modifier = Modifier.weight(1f).height(1.dp).background(tokens.dividerLine))
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onChangePhoneClick() }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("change_phone_button"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = TelefamIcons.RefreshCw,
                        contentDescription = null,
                        tint = tokens.crimsonPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.otp_change_phone),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.crimsonPrimary
                    )
                }

                Spacer(modifier = Modifier.height(22.dp))

                // Security Shield Footer matching reference
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    TelefamShield3D(size = 36.dp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.otp_security_note),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
                        lineHeight = 18.sp
                    )
                }

                Spacer(modifier = Modifier.height(64.dp))
            }
        }
    }
}

@Composable
private fun AuthFeedbackPill(
    feedbackType: AuthFeedbackType,
    rateLimitSeconds: Long,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTelefamTokens.current
    val text = when (feedbackType) {
        AuthFeedbackType.NO_INTERNET -> stringResource(R.string.error_no_internet)
        AuthFeedbackType.RATE_LIMITED -> {
            val mins = (rateLimitSeconds + 59L) / 60L
            stringResource(R.string.error_rate_limited, "${mins}m")
        }
        AuthFeedbackType.GENERIC_ERROR -> stringResource(R.string.error_generic)
        AuthFeedbackType.NONE -> ""
    }
    if (text.isEmpty()) return

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = tokens.crimsonGlow,
        border = BorderStroke(1.dp, tokens.crimsonPrimary.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (feedbackType == AuthFeedbackType.NO_INTERNET) {
                    TelefamIcons.WifiOff
                } else {
                    TelefamIcons.ShieldAlert
                },
                contentDescription = null,
                tint = tokens.crimsonPrimary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
fun TelefamSecurityBlockedScreen(modifier: Modifier = Modifier) {
    val tokens = LocalTelefamTokens.current
    Surface(
        modifier = modifier
            .fillMaxSize()
            .testTag("security_blocked_screen"),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.widthIn(max = 360.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(tokens.crimsonGlow),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = TelefamIcons.ShieldAlert,
                        contentDescription = stringResource(R.string.cd_security_shield),
                        tint = tokens.crimsonPrimary,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = stringResource(R.string.security_blocked_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.security_blocked_message),
                    style = MaterialTheme.typography.bodyLarge,
                    color = tokens.subtleInk,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

private fun generateSecureRandomNonce(byteLength: Int = 32): String {
    val bytes = ByteArray(byteLength)
    SecureRandom().nextBytes(bytes)
    return Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
}
