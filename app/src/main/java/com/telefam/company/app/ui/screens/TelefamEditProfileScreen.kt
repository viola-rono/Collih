package com.telefam.company.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.telefam.company.android.network.CountryCatalog
import com.telefam.company.android.security.CachedUserProfile
import com.telefam.company.android.security.ProfileFieldSanitizer
import com.telefam.company.app.R
import com.telefam.company.app.ui.icons.TelefamIcons
import com.telefam.company.app.ui.theme.LocalTelefamTokens
import java.util.Calendar
import java.util.TimeZone

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelefamEditProfileScreen(
    user: CachedUserProfile,
    detectedCountryIso: String,
    isSaving: Boolean,
    errorMessage: String?,
    onBackClick: () -> Unit,
    onChangeCountryPhoneClick: () -> Unit,
    onSaveClick: (
        displayName: String,
        handle: String,
        bio: String,
        dobIso: String,
        gender: String,
        countryIso: String
    ) -> Unit
) {
    val tokens = LocalTelefamTokens.current

    val effectiveCountryIso = remember(user.countryIso, user.authProvider, detectedCountryIso) {
        if (user.authProvider == "GOOGLE" && !user.phoneVerified) {
            detectedCountryIso
        } else {
            user.countryIso
        }
    }
    val countryOption = CountryCatalog.byIso(effectiveCountryIso) ?: CountryCatalog.countries.first()

    var displayName by remember(user.id) { mutableStateOf(user.displayName) }
    var handle by remember(user.id) { mutableStateOf(user.handle) }
    var bio by remember(user.id) { mutableStateOf(user.bio) }
    var dobIso by remember(user.id) { mutableStateOf(user.dateOfBirth.orEmpty()) }
    var gender by remember(user.id) { mutableStateOf(ProfileFieldSanitizer.normalizeGender(user.gender)) }
    var showDatePicker by remember { mutableStateOf(false) }

    val cleanName = ProfileFieldSanitizer.sanitizeDisplayName(displayName)
    val cleanHandle = ProfileFieldSanitizer.sanitizeUsernameInput(handle)
    val validDob = ProfileFieldSanitizer.validateDobAge13Plus(dobIso)
    val showAgeError = dobIso.isNotBlank() && validDob == null
    val canSave = cleanName.length in 2..50 &&
        ProfileFieldSanitizer.isValidUsername(cleanHandle) &&
        validDob != null &&
        !isSaving

    val genderLabels = listOf(
        "PREFER_NOT_TO_SAY" to stringResource(R.string.gender_prefer_not),
        "MALE" to stringResource(R.string.gender_male),
        "FEMALE" to stringResource(R.string.gender_female),
        "NON_BINARY" to stringResource(R.string.gender_non_binary),
        "OTHER" to stringResource(R.string.gender_other)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 620.dp)
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackClick, modifier = Modifier.testTag("edit_profile_back_button")) {
                Icon(
                    imageVector = TelefamIcons.ArrowLeft,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Text(
                text = stringResource(R.string.profile_edit),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f)
            )
        }

        Column(
            modifier = Modifier
                .widthIn(max = 620.dp)
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            val fieldColors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = tokens.crimsonPrimary,
                unfocusedBorderColor = tokens.inputBorder,
                cursorColor = tokens.crimsonPrimary
            )

            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it.take(50) },
                label = { Text(stringResource(R.string.edit_name_label)) },
                singleLine = true,
                colors = fieldColors,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edit_name_input")
            )

            OutlinedTextField(
                value = handle,
                onValueChange = { handle = ProfileFieldSanitizer.sanitizeUsernameInput(it) },
                label = { Text(stringResource(R.string.edit_username_label)) },
                prefix = { Text("@", color = tokens.subtleInk) },
                singleLine = true,
                colors = fieldColors,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edit_username_input")
            )

            OutlinedTextField(
                value = bio,
                onValueChange = { bio = it.take(160) },
                label = { Text(stringResource(R.string.edit_bio_label)) },
                minLines = 2,
                maxLines = 4,
                colors = fieldColors,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edit_bio_input")
            )

            OutlinedTextField(
                value = dobIso,
                onValueChange = { raw ->
                    dobIso = raw.filter { it.isDigit() || it == '-' }.take(10)
                },
                label = { Text(stringResource(R.string.edit_dob_label)) },
                placeholder = { Text(stringResource(R.string.edit_dob_hint)) },
                isError = showAgeError,
                supportingText = if (showAgeError) {
                    { Text(stringResource(R.string.edit_age_error), color = tokens.crimsonPrimary) }
                } else {
                    null
                },
                trailingIcon = {
                    IconButton(onClick = { showDatePicker = true }, modifier = Modifier.testTag("edit_dob_picker_button")) {
                        Icon(
                            imageVector = TelefamIcons.Calendar,
                            contentDescription = stringResource(R.string.edit_dob_label),
                            tint = tokens.crimsonPrimary
                        )
                    }
                },
                singleLine = true,
                colors = fieldColors,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edit_dob_input")
            )

            Text(
                text = stringResource(R.string.edit_gender_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onBackground
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                genderLabels.forEach { (key, label) ->
                    val selected = gender == key
                    Surface(
                        onClick = { gender = key },
                        shape = RoundedCornerShape(20.dp),
                        color = if (selected) tokens.crimsonPrimary else MaterialTheme.colorScheme.surface,
                        border = if (selected) null else BorderStroke(1.dp, tokens.inputBorder),
                        modifier = Modifier.testTag("edit_gender_${key.lowercase()}")
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }
            }

            Text(
                text = stringResource(R.string.edit_country_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onBackground
            )

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = tokens.iconChipSurface,
                border = BorderStroke(1.dp, tokens.inputBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onChangeCountryPhoneClick)
                    .testTag("edit_country_phone_row")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${countryOption.flagEmoji}  ${countryOption.name} (${countryOption.dialCode})",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    if (!user.phoneMasked.isNullOrBlank()) {
                        Text(
                            text = user.phoneMasked.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.subtleInk,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                    TextButton(
                        onClick = onChangeCountryPhoneClick,
                        modifier = Modifier.testTag("edit_change_country_phone_button")
                    ) {
                        Text(
                            text = stringResource(R.string.edit_phone_change),
                            color = tokens.crimsonPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.crimsonPrimary,
                    modifier = Modifier.testTag("edit_profile_error")
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Button(
                onClick = {
                    if (canSave) {
                        onSaveClick(
                            cleanName,
                            cleanHandle,
                            ProfileFieldSanitizer.sanitizeBio(bio),
                            validDob,
                            gender,
                            countryOption.isoCode
                        )
                    }
                },
                enabled = canSave,
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.crimsonPrimary,
                    contentColor = Color.White,
                    disabledContainerColor = tokens.crimsonPrimary.copy(alpha = 0.42f),
                    disabledContentColor = Color.White.copy(alpha = 0.78f)
                ),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("edit_profile_save_button")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp)
                    )
                } else {
                    Text(
                        text = stringResource(R.string.edit_save),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    if (showDatePicker) {
        val maxDobMillis = remember {
            Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                add(Calendar.YEAR, -13)
            }.timeInMillis
        }
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = maxDobMillis,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= maxDobMillis
            }
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    val millis = datePickerState.selectedDateMillis
                    if (millis != null) {
                        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = millis }
                        dobIso = String.format(
                            "%04d-%02d-%02d",
                            c.get(Calendar.YEAR),
                            c.get(Calendar.MONTH) + 1,
                            c.get(Calendar.DAY_OF_MONTH)
                        )
                    }
                    showDatePicker = false
                }) {
                    Text(stringResource(R.string.crop_apply), color = tokens.crimsonPrimary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.cd_close))
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }
}
