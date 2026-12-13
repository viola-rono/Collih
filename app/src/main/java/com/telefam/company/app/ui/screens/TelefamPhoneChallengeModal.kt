package com.telefam.company.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.telefam.company.android.network.CountryOption
import com.telefam.company.app.R
import com.telefam.company.app.ui.icons.TelefamIcons
import com.telefam.company.app.ui.icons.TelefamShield3D
import com.telefam.company.app.ui.theme.LocalTelefamTokens

@Composable
fun TelefamPhoneChallengeModal(
    selectedCountry: CountryOption,
    filteredCountries: List<CountryOption>,
    countrySearchQuery: String,
    phoneNumberInput: String,
    isPhoneValid: Boolean,
    otpCode: String,
    otpSentFormattedPhone: String?,
    isBusy: Boolean,
    resendCountdownSeconds: Long,
    errorMessage: String?,
    allowDismiss: Boolean,
    onDismiss: () -> Unit,
    onCountrySelected: (CountryOption) -> Unit,
    onCountrySearchChanged: (String) -> Unit,
    onPhoneNumberChanged: (String) -> Unit,
    onSendOtpClick: () -> Unit,
    onOtpChanged: (String) -> Unit,
    onVerifyClick: () -> Unit,
    onChangePhoneClick: () -> Unit
) {
    if (allowDismiss) {
        TelefamPhoneVerificationScreenContent(
            selectedCountry = selectedCountry,
            filteredCountries = filteredCountries,
            countrySearchQuery = countrySearchQuery,
            phoneNumberInput = phoneNumberInput,
            isPhoneValid = isPhoneValid,
            otpCode = otpCode,
            otpSentFormattedPhone = otpSentFormattedPhone,
            isBusy = isBusy,
            resendCountdownSeconds = resendCountdownSeconds,
            errorMessage = errorMessage,
            showBackButton = true,
            onDismiss = onDismiss,
            onCountrySelected = onCountrySelected,
            onCountrySearchChanged = onCountrySearchChanged,
            onPhoneNumberChanged = onPhoneNumberChanged,
            onSendOtpClick = onSendOtpClick,
            onOtpChanged = onOtpChanged,
            onVerifyClick = onVerifyClick,
            onChangePhoneClick = onChangePhoneClick
        )
    } else {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false
            )
        ) {
            TelefamPhoneVerificationScreenContent(
                selectedCountry = selectedCountry,
                filteredCountries = filteredCountries,
                countrySearchQuery = countrySearchQuery,
                phoneNumberInput = phoneNumberInput,
                isPhoneValid = isPhoneValid,
                otpCode = otpCode,
                otpSentFormattedPhone = otpSentFormattedPhone,
                isBusy = isBusy,
                resendCountdownSeconds = resendCountdownSeconds,
                errorMessage = errorMessage,
                showBackButton = false,
                onDismiss = {},
                onCountrySelected = onCountrySelected,
                onCountrySearchChanged = onCountrySearchChanged,
                onPhoneNumberChanged = onPhoneNumberChanged,
                onSendOtpClick = onSendOtpClick,
                onOtpChanged = onOtpChanged,
                onVerifyClick = onVerifyClick,
                onChangePhoneClick = onChangePhoneClick
            )
        }
    }
}

@Composable
private fun TelefamPhoneVerificationScreenContent(
    selectedCountry: CountryOption,
    filteredCountries: List<CountryOption>,
    countrySearchQuery: String,
    phoneNumberInput: String,
    isPhoneValid: Boolean,
    otpCode: String,
    otpSentFormattedPhone: String?,
    isBusy: Boolean,
    resendCountdownSeconds: Long,
    errorMessage: String?,
    showBackButton: Boolean,
    onDismiss: () -> Unit,
    onCountrySelected: (CountryOption) -> Unit,
    onCountrySearchChanged: (String) -> Unit,
    onPhoneNumberChanged: (String) -> Unit,
    onSendOtpClick: () -> Unit,
    onOtpChanged: (String) -> Unit,
    onVerifyClick: () -> Unit,
    onChangePhoneClick: () -> Unit
) {
    val tokens = LocalTelefamTokens.current
    var showCountrySheet by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .testTag("phone_challenge_modal"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showBackButton) {
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("phone_challenge_back_button")) {
                        Icon(
                            imageVector = TelefamIcons.ArrowLeft,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.phone_challenge_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
                TelefamShield3D(size = 28.dp)
            }

            Spacer(modifier = Modifier.height(24.dp))

            if (otpSentFormattedPhone.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = { showCountrySheet = true },
                        shape = RoundedCornerShape(14.dp),
                        color = tokens.iconChipSurface,
                        border = BorderStroke(1.dp, tokens.inputBorder),
                        modifier = Modifier
                            .height(56.dp)
                            .testTag("phone_challenge_country_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = selectedCountry.flagEmoji)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = selectedCountry.dialCode,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = TelefamIcons.ChevronDown,
                                contentDescription = stringResource(R.string.cd_country_picker),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = phoneNumberInput,
                        onValueChange = onPhoneNumberChanged,
                        placeholder = { Text(selectedCountry.sampleHint) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = tokens.crimsonPrimary,
                            unfocusedBorderColor = tokens.inputBorder,
                            cursorColor = tokens.crimsonPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("phone_challenge_number_input")
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                Button(
                    onClick = onSendOtpClick,
                    enabled = isPhoneValid && !isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.crimsonPrimary,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("phone_challenge_send_otp_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    } else {
                        Icon(imageVector = TelefamIcons.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.auth_send_otp), style = MaterialTheme.typography.titleMedium)
                    }
                }
            } else {
                Text(
                    text = otpSentFormattedPhone,
                    style = MaterialTheme.typography.titleLarge,
                    color = tokens.crimsonPrimary,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(18.dp))

                OutlinedTextField(
                    value = otpCode,
                    onValueChange = onOtpChanged,
                    placeholder = { Text("000000") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = tokens.crimsonPrimary,
                        unfocusedBorderColor = tokens.inputBorder,
                        cursorColor = tokens.crimsonPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("phone_challenge_otp_input")
                )

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = onVerifyClick,
                    enabled = otpCode.length == 6 && !isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.crimsonPrimary,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("phone_challenge_verify_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    } else {
                        Icon(imageVector = TelefamIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.otp_verify), style = MaterialTheme.typography.titleMedium)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onChangePhoneClick) {
                        Text(stringResource(R.string.otp_change_phone), color = tokens.crimsonPrimary)
                    }
                    if (resendCountdownSeconds > 0L) {
                        Text(
                            text = String.format("%02d:%02d", resendCountdownSeconds / 60L, resendCountdownSeconds % 60L),
                            style = MaterialTheme.typography.labelLarge,
                            color = tokens.crimsonPrimary
                        )
                    } else {
                        TextButton(onClick = onSendOtpClick) {
                            Text(stringResource(R.string.otp_resend_now), color = tokens.crimsonPrimary)
                        }
                    }
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.crimsonPrimary,
                    modifier = Modifier.testTag("phone_challenge_error")
                )
            }
        }
    }

    if (showCountrySheet) {
        PhoneChallengeCountryPickerSheet(
            searchQuery = countrySearchQuery,
            countries = filteredCountries,
            selectedIso = selectedCountry.isoCode,
            onSearchChange = onCountrySearchChanged,
            onSelect = {
                onCountrySelected(it)
                showCountrySheet = false
            },
            onDismiss = {
                onCountrySearchChanged("")
                showCountrySheet = false
            }
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PhoneChallengeCountryPickerSheet(
    searchQuery: String,
    countries: List<CountryOption>,
    selectedIso: String,
    onSearchChange: (String) -> Unit,
    onSelect: (CountryOption) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalTelefamTokens.current
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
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
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))
            androidx.compose.foundation.lazy.LazyColumn(modifier = Modifier.height(340.dp)) {
                items(countries.size, key = { countries[it].isoCode }) { idx ->
                    val country = countries[idx]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (country.isoCode == selectedIso) tokens.crimsonGlow else Color.Transparent
                            )
                            .clickable { onSelect(country) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = country.flagEmoji)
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
