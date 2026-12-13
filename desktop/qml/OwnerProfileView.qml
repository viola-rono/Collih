import QtQuick
import QtQuick.Controls
import QtQuick.Dialogs
import QtQuick.Layouts

Item {
    id: profileRoot
    property color crimson
    property color cardSurface
    property color chipSurface
    property color inkPrimary
    property color inkSubtle
    property color borderStroke

    signal openSettingsRequested()

    property int activeBgIndex: 0
    property int selectedFilter: 0
    property int targetSlotIndex: -1
    property string pendingMediaPath: ""
    property bool pendingIsAvatar: true

    Timer {
        interval: 5000
        running: telefamBridge.backgroundUrls.length > 1
        repeat: true
        onTriggered: {
            profileRoot.activeBgIndex = (profileRoot.activeBgIndex + 1) % telefamBridge.backgroundUrls.length
        }
    }

    Connections {
        target: telefamBridge
        function onProfileSaved() {
            editDialog.close()
        }
        function onPhoneLinkOtpRequested() {
            phoneChallengeOtpMode = true
        }
        function onPhoneLinkVerified() {
            phoneChallengeOtpMode = false
            phoneChallengeDialog.close()
        }
    }

    property bool phoneChallengeOtpMode: false

    ScrollView {
        anchors.fill: parent
        contentWidth: availableWidth

        ColumnLayout {
            width: Math.min(parent.width, 640)
            anchors.horizontalCenter: parent.horizontalCenter
            spacing: 0

            // Curved Cover Header + 5s Crossfade Carousel
            Item {
                Layout.fillWidth: true
                Layout.preferredHeight: 220

                Rectangle {
                    anchors.top: parent.top
                    anchors.left: parent.left
                    anchors.right: parent.right
                    height: 176
                    radius: 20
                    clip: true
                    color: crimson

                    Image {
                        anchors.fill: parent
                        fillMode: Image.PreserveAspectCrop
                        visible: telefamBridge.backgroundUrls.length > 0
                        source: telefamBridge.backgroundUrls.length > 0
                            ? telefamBridge.backgroundUrls[profileRoot.activeBgIndex % telefamBridge.backgroundUrls.length]
                            : ""
                    }

                    Button {
                        anchors.right: parent.right
                        anchors.bottom: parent.bottom
                        anchors.margins: 12
                        text: "Change Background"
                        onClicked: bgManagerDialog.open()
                    }
                }

                // Avatar + Right Action Row
                RowLayout {
                    anchors.left: parent.left
                    anchors.right: parent.right
                    anchors.bottom: parent.bottom
                    anchors.leftMargin: 16
                    anchors.rightMargin: 16
                    spacing: 12

                    Rectangle {
                        width: 108
                        height: 108
                        radius: 54
                        color: cardSurface
                        border.color: borderStroke
                        border.width: 3

                        Image {
                            anchors.fill: parent
                            anchors.margins: 4
                            fillMode: Image.PreserveAspectCrop
                            source: telefamBridge.avatarUrl
                            visible: telefamBridge.avatarUrl.length > 0
                        }

                        Button {
                            anchors.right: parent.right
                            anchors.bottom: parent.bottom
                            width: 32
                            height: 32
                            text: "+"
                            onClicked: {
                                profileRoot.pendingIsAvatar = true
                                profileRoot.targetSlotIndex = -1
                                mediaFileDialog.open()
                            }
                        }
                    }

                    Item { Layout.fillWidth: true }

                    Button {
                        text: "Edit Profile"
                        onClicked: {
                            nameInput.text = telefamBridge.displayName
                            handleInput.text = telefamBridge.handle
                            bioInput.text = telefamBridge.bio
                            dobInput.text = telefamBridge.dateOfBirth
                            editDialog.open()
                        }
                    }

                    Button {
                        text: "Settings"
                        onClicked: profileRoot.openSettingsRequested()
                    }
                }
            }

            // Offline Queue / Upload Progress Banner
            Rectangle {
                Layout.fillWidth: true
                Layout.margins: 16
                Layout.preferredHeight: 46
                radius: 12
                color: chipSurface
                visible: telefamBridge.uploadProgress > 0 || telefamBridge.uploadFailed || telefamBridge.pendingSyncCount > 0

                RowLayout {
                    anchors.fill: parent
                    anchors.margins: 10
                    ProgressBar {
                        Layout.fillWidth: true
                        from: 0
                        to: 100
                        value: telefamBridge.uploadProgress
                        visible: telefamBridge.uploadProgress > 0
                    }
                    Text {
                        text: telefamBridge.uploadFailed ? "Error has occurred, try again" : ("Pending sync: " + telefamBridge.pendingSyncCount)
                        color: inkPrimary
                        font.family: "Inter"
                        font.pixelSize: 12
                    }
                    Button {
                        text: "Retry"
                        onClicked: telefamBridge.retryPendingSync()
                    }
                }
            }

            // Identity Block (No Verification Badge)
            ColumnLayout {
                Layout.fillWidth: true
                Layout.margins: 16
                spacing: 4

                Text {
                    text: telefamBridge.displayName
                    font.family: "Inter"
                    font.pixelSize: 22
                    font.bold: true
                    color: inkPrimary
                }
                Text {
                    text: "@" + telefamBridge.handle
                    font.family: "Inter"
                    font.pixelSize: 14
                    color: inkSubtle
                }
                Text {
                    text: "“" + (telefamBridge.bio.length > 0 ? telefamBridge.bio : "Telefam User") + "  [" + telefamBridge.countryIso + "]"
                    font.family: "Inter"
                    font.pixelSize: 14
                    color: inkPrimary
                    wrapMode: Text.WordWrap
                    Layout.fillWidth: true
                    Layout.topMargin: 6
                }
            }

            // Followers / Following (Coming Soon) + Share Profile
            RowLayout {
                Layout.fillWidth: true
                Layout.leftMargin: 16
                Layout.rightMargin: 16
                spacing: 12

                ColumnLayout {
                    Layout.fillWidth: true
                    Text { text: "Coming Soon"; color: crimson; font.bold: true; Layout.alignment: Qt.AlignHCenter }
                    Text { text: "Followers"; color: inkSubtle; Layout.alignment: Qt.AlignHCenter }
                }
                ColumnLayout {
                    Layout.fillWidth: true
                    Text { text: "Coming Soon"; color: crimson; font.bold: true; Layout.alignment: Qt.AlignHCenter }
                    Text { text: "Following"; color: inkSubtle; Layout.alignment: Qt.AlignHCenter }
                }
                Button {
                    text: "Share Profile"
                    onClicked: {
                        // Clipboard copy placeholder avoided: invoke standard link dialog/info cleanly
                        shareDialog.open()
                    }
                }
            }

            // Filter Chips
            RowLayout {
                Layout.fillWidth: true
                Layout.margins: 16
                spacing: 8
                Repeater {
                    model: ["Posts", "Reposts", "Locked", "Saved"]
                    Button {
                        text: modelData
                        highlighted: profileRoot.selectedFilter === index
                        onClicked: profileRoot.selectedFilter = index
                    }
                }
            }

            // 3-Column Coming Soon Grid
            GridLayout {
                Layout.fillWidth: true
                Layout.leftMargin: 16
                Layout.rightMargin: 16
                Layout.bottomMargin: 24
                columns: 3
                columnSpacing: 8
                rowSpacing: 8

                Repeater {
                    model: 6
                    Rectangle {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 130
                        radius: 12
                        color: cardSurface
                        border.color: borderStroke
                        Text {
                            anchors.centerIn: parent
                            text: "Coming Soon"
                            color: inkSubtle
                            font.family: "Inter"
                            font.pixelSize: 12
                        }
                    }
                }
            }
        }
    }

    FileDialog {
        id: mediaFileDialog
        title: "Select Photo"
        nameFilters: ["Images (*.png *.jpg *.jpeg *.webp)"]
        onAccepted: {
            profileRoot.pendingMediaPath = selectedFile.toString()
            cropZoomSlider.value = 1.0
            cropDialog.open()
        }
    }

    Dialog {
        id: cropDialog
        modal: true
        anchors.centerIn: parent
        title: "Crop Photo"
        standardButtons: Dialog.Ok | Dialog.Cancel
        onAccepted: {
            const half = 0.5 / cropZoomSlider.value
            telefamBridge.uploadSanitizedMedia(
                profileRoot.pendingMediaPath,
                profileRoot.pendingIsAvatar,
                profileRoot.targetSlotIndex,
                0.5 - half,
                0.5 - half,
                0.5 + half,
                0.5 + half
            )
        }
        ColumnLayout {
            spacing: 10
            width: 320
            Image {
                Layout.fillWidth: true
                Layout.preferredHeight: 220
                fillMode: Image.PreserveAspectCrop
                source: profileRoot.pendingMediaPath
                scale: cropZoomSlider.value
                clip: true
            }
            Slider {
                id: cropZoomSlider
                Layout.fillWidth: true
                from: 1.0
                to: 3.0
                value: 1.0
            }
        }
    }

    Dialog {
        id: bgManagerDialog
        modal: true
        anchors.centerIn: parent
        title: "Background (" + telefamBridge.backgroundUrls.length + "/5)"
        standardButtons: Dialog.Close
        ColumnLayout {
            width: 360
            spacing: 10
            Repeater {
                model: telefamBridge.backgroundUrls
                RowLayout {
                    Layout.fillWidth: true
                    Image {
                        width: 84
                        height: 48
                        fillMode: Image.PreserveAspectCrop
                        source: modelData
                    }
                    Item { Layout.fillWidth: true }
                    Button {
                        text: "Replace"
                        onClicked: {
                            profileRoot.pendingIsAvatar = false
                            profileRoot.targetSlotIndex = index
                            bgManagerDialog.close()
                            mediaFileDialog.open()
                        }
                    }
                    Button {
                        text: "Delete"
                        onClicked: telefamBridge.deleteBackgroundSlot(index)
                    }
                }
            }
            Button {
                Layout.fillWidth: true
                text: "Add Photo"
                visible: telefamBridge.backgroundUrls.length < 5
                onClicked: {
                    profileRoot.pendingIsAvatar = false
                    profileRoot.targetSlotIndex = -1
                    bgManagerDialog.close()
                    mediaFileDialog.open()
                }
            }
        }
    }

    Dialog {
        id: editDialog
        modal: true
        anchors.centerIn: parent
        title: "Edit Profile"
        standardButtons: Dialog.Cancel
        ColumnLayout {
            width: 360
            spacing: 10
            TextField { id: nameInput; Layout.fillWidth: true; placeholderText: "Name" }
            TextField { id: handleInput; Layout.fillWidth: true; placeholderText: "Username" }
            TextField { id: bioInput; Layout.fillWidth: true; placeholderText: "Bio" }
            TextField { id: dobInput; Layout.fillWidth: true; placeholderText: "YYYY-MM-DD" }
            Text {
                text: "Age 13+ required"
                color: crimson
                visible: dobInput.text.length > 0 && !telefamBridge.isValidAge13Plus(dobInput.text)
            }
            ComboBox {
                id: genderBox
                Layout.fillWidth: true
                model: ["PREFER_NOT_TO_SAY", "MALE", "FEMALE", "NON_BINARY"]
            }
            Button {
                Layout.fillWidth: true
                text: "Country: " + telefamBridge.countryIso + " (Verify Phone)"
                onClicked: phoneChallengeDialog.open()
            }
            Button {
                Layout.fillWidth: true
                text: "Save"
                enabled: telefamBridge.isValidAge13Plus(dobInput.text)
                onClicked: telefamBridge.saveProfileEdit(
                    nameInput.text,
                    handleInput.text,
                    bioInput.text,
                    dobInput.text,
                    genderBox.currentText,
                    telefamBridge.countryIso
                )
            }
        }
    }

    Dialog {
        id: phoneChallengeDialog
        modal: true
        closePolicy: telefamBridge.requiresPhoneVerification ? Popup.NoAutoClose : Popup.CloseOnEscape
        visible: telefamBridge.requiresPhoneVerification
        anchors.centerIn: parent
        title: "Verify Phone"
        ColumnLayout {
            width: 340
            spacing: 10
            TextField {
                id: challengePhoneInput
                Layout.fillWidth: true
                placeholderText: "Phone number"
                visible: !profileRoot.phoneChallengeOtpMode
                onTextChanged: telefamBridge.updatePhone(telefamBridge.countryIso, "+254", text)
            }
            Button {
                Layout.fillWidth: true
                text: "Send OTP"
                visible: !profileRoot.phoneChallengeOtpMode
                enabled: telefamBridge.isPhoneValid
                onClicked: telefamBridge.requestPhoneLinkOtp(telefamBridge.countryIso, "+254", challengePhoneInput.text)
            }
            TextField {
                id: challengeOtpInput
                Layout.fillWidth: true
                placeholderText: "••••••"
                maximumLength: 6
                visible: profileRoot.phoneChallengeOtpMode
            }
            Button {
                Layout.fillWidth: true
                text: "Verify OTP"
                visible: profileRoot.phoneChallengeOtpMode
                enabled: challengeOtpInput.text.length === 6
                onClicked: telefamBridge.verifyPhoneLinkOtp(telefamBridge.countryIso, "+254", challengePhoneInput.text, challengeOtpInput.text)
            }
        }
    }

    Dialog {
        id: shareDialog
        modal: true
        anchors.centerIn: parent
        title: "Share Profile"
        standardButtons: Dialog.Ok
        TextField {
            readOnly: true
            text: "https://telefam.company/@" + telefamBridge.handle
            selectByMouse: true
        }
    }
}
