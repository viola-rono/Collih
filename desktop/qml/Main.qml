import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

ApplicationWindow {
    id: root
    width: 1120
    height: 760
    minimumWidth: 420
    minimumHeight: 620
    visible: true
    title: "Telefam"

    readonly property bool isDark: Application.styleHints.colorScheme === Qt.ColorScheme.Dark
    readonly property color crimson: isDark ? "#E61022" : "#D90416"
    readonly property color bgCanvas: isDark ? "#050506" : "#FDF7F8"
    readonly property color cardSurface: isDark ? "#121215" : "#FFFFFF"
    readonly property color chipSurface: isDark ? "#1C1C22" : "#F3F4F6"
    readonly property color inkPrimary: isDark ? "#F5F5F7" : "#111114"
    readonly property color inkSubtle: isDark ? "#9CA3AF" : "#6B7280"
    readonly property color borderStroke: isDark ? "#272730" : "#DADCE2"

    property bool otpStage: false
    property string selectedIso: "KE"
    property string selectedDial: "+254"
    property string activeNavTab: "Home"
    property string comingSoonLabel: ""

    color: bgCanvas

    Connections {
        target: telefamBridge
        function onOtpRequested() {
            root.otpStage = true
        }
    }

    // Strict Tamper Block Screen
    Rectangle {
        anchors.fill: parent
        color: bgCanvas
        visible: telefamBridge.deviceBlocked

        ColumnLayout {
            anchors.centerIn: parent
            spacing: 12
            Text {
                text: "Device Security"
                font.family: "Inter"
                font.pixelSize: 22
                font.bold: true
                color: inkPrimary
                Layout.alignment: Qt.AlignHCenter
            }
            Text {
                text: "Access restricted on modified devices."
                font.family: "Inter"
                font.pixelSize: 15
                color: inkSubtle
                Layout.alignment: Qt.AlignHCenter
            }
        }
    }

    // Desktop Auth & OTP View
    Item {
        anchors.fill: parent
        visible: !telefamBridge.deviceBlocked && !telefamBridge.isAuthenticated

        Rectangle {
            width: Math.min(parent.width - 48, 440)
            height: authCol.implicitHeight + 48
            anchors.centerIn: parent
            radius: 24
            color: cardSurface
            border.color: borderStroke
            border.width: 1

            ColumnLayout {
                id: authCol
                anchors.fill: parent
                anchors.margins: 24
                spacing: 16

                Rectangle {
                    width: 64
                    height: 64
                    radius: 16
                    color: crimson
                    Layout.alignment: Qt.AlignHCenter
                    Image {
                        anchors.centerIn: parent
                        width: 44
                        height: 44
                        source: "qrc:/qt/qml/Telefam/Desktop/resources/telefam_icon.png"
                        fillMode: Image.PreserveAspectFit
                    }
                }

                Row {
                    Layout.alignment: Qt.AlignHCenter
                    Text { text: "Tele"; font.family: "Inter"; font.pixelSize: 32; font.bold: true; color: inkPrimary }
                    Text { text: "fam"; font.family: "Inter"; font.pixelSize: 32; font.bold: true; color: crimson }
                }

                Text {
                    text: "Connect • Learn • Grow"
                    font.family: "Inter"
                    font.pixelSize: 13
                    color: inkSubtle
                    Layout.alignment: Qt.AlignHCenter
                }

                // Phone Entry Section
                ColumnLayout {
                    Layout.fillWidth: true
                    spacing: 12
                    visible: !root.otpStage

                    Text {
                        text: "Enter Your Phone Number"
                        font.family: "Inter"
                        font.pixelSize: 17
                        font.bold: true
                        color: inkPrimary
                    }

                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 10
                        ComboBox {
                            id: countryCombo
                            model: ["KE +254", "UG +256", "TZ +255", "US +1", "GB +44", "IN +91", "NG +234"]
                            onCurrentTextChanged: {
                                const parts = currentText.split(" ")
                                root.selectedIso = parts[0]
                                root.selectedDial = parts[1]
                                telefamBridge.updatePhone(root.selectedIso, root.selectedDial, phoneField.text)
                            }
                        }
                        TextField {
                            id: phoneField
                            Layout.fillWidth: true
                            placeholderText: "Phone number"
                            font.family: "Inter"
                            onTextChanged: telefamBridge.updatePhone(root.selectedIso, root.selectedDial, text)
                        }
                    }

                    Button {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 48
                        text: "Send OTP"
                        enabled: telefamBridge.isPhoneValid
                        background: Rectangle {
                            radius: 24
                            color: parent.enabled ? crimson : Qt.rgba(crimson.r, crimson.g, crimson.b, 0.45)
                        }
                        contentItem: Text {
                            text: parent.text
                            color: "#FFFFFF"
                            font.family: "Inter"
                            font.bold: true
                            horizontalAlignment: Text.AlignHCenter
                            verticalAlignment: Text.AlignVCenter
                        }
                        onClicked: telefamBridge.requestOtp(root.selectedIso, root.selectedDial, phoneField.text)
                    }

                    Text {
                        text: "OR"
                        font.family: "Inter"
                        font.pixelSize: 12
                        font.bold: true
                        color: inkSubtle
                        Layout.alignment: Qt.AlignHCenter
                    }

                    Button {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 46
                        text: "Continue with Google"
                        background: Rectangle {
                            radius: 23
                            color: "transparent"
                            border.color: crimson
                            border.width: 1
                        }
                        contentItem: Text {
                            text: parent.text
                            color: inkPrimary
                            font.family: "Inter"
                            font.bold: true
                            horizontalAlignment: Text.AlignHCenter
                            verticalAlignment: Text.AlignVCenter
                        }
                        onClicked: telefamBridge.startGoogleSignIn(root.selectedIso)
                    }
                }

                // OTP Verification Section
                ColumnLayout {
                    Layout.fillWidth: true
                    spacing: 12
                    visible: root.otpStage

                    Text {
                        text: "We've sent a verification code to " + telefamBridge.formattedPhone
                        font.family: "Inter"
                        font.pixelSize: 14
                        color: inkPrimary
                        wrapMode: Text.WordWrap
                        Layout.fillWidth: true
                    }

                    TextField {
                        id: otpField
                        Layout.fillWidth: true
                        placeholderText: "••••••"
                        maximumLength: 6
                        horizontalAlignment: Text.AlignHCenter
                        font.family: "Inter"
                        font.pixelSize: 22
                    }

                    Button {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 48
                        text: "Verify OTP"
                        enabled: otpField.text.length === 6
                        background: Rectangle {
                            radius: 24
                            color: parent.enabled ? crimson : Qt.rgba(crimson.r, crimson.g, crimson.b, 0.45)
                        }
                        contentItem: Text {
                            text: parent.text
                            color: "#FFFFFF"
                            font.family: "Inter"
                            font.bold: true
                            horizontalAlignment: Text.AlignHCenter
                            verticalAlignment: Text.AlignVCenter
                        }
                        onClicked: telefamBridge.verifyOtp(root.selectedIso, root.selectedDial, phoneField.text, otpField.text)
                    }

                    Button {
                        Layout.alignment: Qt.AlignHCenter
                        flat: true
                        enabled: telefamBridge.resendSeconds === 0
                        text: telefamBridge.resendSeconds > 0
                            ? ("Resend (" + telefamBridge.resendSeconds + "s)")
                            : "Resend"
                        onClicked: telefamBridge.requestOtp(root.selectedIso, root.selectedDial, phoneField.text)
                    }

                    Button {
                        Layout.alignment: Qt.AlignHCenter
                        flat: true
                        text: "Change phone number"
                        onClicked: root.otpStage = false
                    }
                }

                Text {
                    text: telefamBridge.statusBanner
                    color: crimson
                    font.family: "Inter"
                    font.pixelSize: 13
                    visible: telefamBridge.statusBanner.length > 0
                    Layout.alignment: Qt.AlignHCenter
                }
            }
        }
    }

    // Adaptive Desktop Home Layout (Left Navigation Sidebar + Center Content + Right Rail)
    RowLayout {
        anchors.fill: parent
        spacing: 0
        visible: !telefamBridge.deviceBlocked && telefamBridge.isAuthenticated

        // Left Persistent Desktop Rail
        Rectangle {
            Layout.preferredWidth: root.width > 820 ? 220 : 72
            Layout.fillHeight: true
            color: cardSurface
            border.color: borderStroke
            border.width: 1

            ColumnLayout {
                anchors.fill: parent
                anchors.margins: 14
                spacing: 10

                RowLayout {
                    spacing: 10
                    Image {
                        width: 34
                        height: 34
                        source: "qrc:/qt/qml/Telefam/Desktop/resources/telefam_icon.png"
                    }
                    Text {
                        visible: root.width > 820
                        text: "Telefam"
                        font.family: "Inter"
                        font.pixelSize: 20
                        font.bold: true
                        color: inkPrimary
                    }
                }

                Repeater {
                    model: ["Home", "Reels", "Post", "Chats", "Profile"]
                    Button {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 44
                        flat: root.activeNavTab !== modelData
                        onClicked: {
                            if (modelData === "Home" || modelData === "Profile") {
                                root.activeNavTab = modelData
                                if (modelData === "Profile") telefamBridge.fetchProfile()
                            } else {
                                root.comingSoonLabel = modelData
                            }
                        }
                        contentItem: RowLayout {
                            spacing: 8
                            Rectangle {
                                visible: modelData === "Profile"
                                width: 24
                                height: 24
                                radius: 12
                                clip: true
                                color: chipSurface
                                Image {
                                    anchors.fill: parent
                                    fillMode: Image.PreserveAspectCrop
                                    source: telefamBridge.avatarUrl
                                    visible: telefamBridge.avatarUrl.length > 0
                                }
                            }
                            Text {
                                text: root.width > 820 ? modelData : modelData.slice(0, 1)
                                font.family: "Inter"
                                font.bold: root.activeNavTab === modelData
                                color: root.activeNavTab === modelData ? crimson : inkPrimary
                                Layout.fillWidth: true
                            }
                        }
                    }
                }

                Item { Layout.fillHeight: true }

                Button {
                    Layout.fillWidth: true
                    text: root.width > 820 ? "Log Out" : "Out"
                    onClicked: telefamBridge.logout()
                }
            }
        }

        // Center Content Column (Home Feed or Owner Profile)
        Item {
            Layout.fillWidth: true
            Layout.fillHeight: true

            ColumnLayout {
                anchors.fill: parent
                spacing: 12
                visible: root.activeNavTab === "Home"

                Rectangle {
                    Layout.fillWidth: true
                    Layout.preferredHeight: 58
                    color: cardSurface
                    RowLayout {
                        anchors.fill: parent
                        anchors.margins: 14
                        spacing: 10
                        Item { Layout.fillWidth: true }
                        Button { text: "Search"; onClicked: root.comingSoonLabel = "Search" }
                        Button { text: "Notifications"; onClicked: root.comingSoonLabel = "Notifications" }
                        Button {
                            text: "Contacts"
                            onClicked: {
                                root.activeNavTab = "Contacts"
                                telefamBridge.loadContacts(false)
                            }
                        }
                    }
                }

                ListView {
                    Layout.fillWidth: true
                    Layout.fillHeight: true
                    Layout.maximumWidth: 620
                    Layout.alignment: Qt.AlignHCenter
                    spacing: 12
                    model: 3
                    delegate: Rectangle {
                        width: ListView.view.width
                        height: 180
                        radius: 18
                        color: cardSurface
                        border.color: borderStroke
                        Text {
                            anchors.centerIn: parent
                            text: "Coming Soon"
                            font.family: "Inter"
                            font.pixelSize: 15
                            color: inkSubtle
                        }
                    }
                }
            }

            OwnerProfileView {
                anchors.fill: parent
                visible: root.activeNavTab === "Profile"
                crimson: root.crimson
                cardSurface: root.cardSurface
                chipSurface: root.chipSurface
                inkPrimary: root.inkPrimary
                inkSubtle: root.inkSubtle
                borderStroke: root.borderStroke
                onOpenSettingsRequested: root.comingSoonLabel = "Settings"
            }

            ContactsView {
                anchors.fill: parent
                visible: root.activeNavTab === "Contacts"
                crimson: root.crimson
                bgCanvas: root.bgCanvas
                cardSurface: root.cardSurface
                chipSurface: root.chipSurface
                inkPrimary: root.inkPrimary
                inkSubtle: root.inkSubtle
                borderStroke: root.borderStroke
                onBackRequested: root.activeNavTab = "Home"
                onOpenComingSoonRequested: (title) => root.comingSoonLabel = title
            }
        }

        // Right Community Rail (Visible on Wide Desktop)
        Rectangle {
            visible: root.width > 1000
            Layout.preferredWidth: 260
            Layout.fillHeight: true
            color: cardSurface
            border.color: borderStroke
            border.width: 1

            ColumnLayout {
                anchors.fill: parent
                anchors.margins: 16
                spacing: 12
                Text {
                    text: "Stories"
                    font.family: "Inter"
                    font.bold: true
                    font.pixelSize: 16
                    color: inkPrimary
                }
                Rectangle {
                    Layout.fillWidth: true
                    Layout.preferredHeight: 120
                    radius: 14
                    color: chipSurface
                    Text {
                        anchors.centerIn: parent
                        text: "Coming Soon"
                        color: inkSubtle
                    }
                }
                Item { Layout.fillHeight: true }
            }
        }
    }

    Dialog {
        id: comingSoonDialog
        visible: root.comingSoonLabel.length > 0
        modal: true
        anchors.centerIn: parent
        title: root.comingSoonLabel
        standardButtons: Dialog.Ok
        onClosed: root.comingSoonLabel = ""
        Label {
            text: "Coming Soon"
            color: crimson
            font.family: "Inter"
            font.bold: true
        }
    }
}
