import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

Item {
    id: contactsRoot

    required property color crimson
    required property color bgCanvas
    required property color cardSurface
    required property color chipSurface
    required property color inkPrimary
    required property color inkSubtle
    required property color borderStroke

    signal backRequested()
    signal openComingSoonRequested(string featureTitle)

    readonly property color friendsGreen: "#1EA853"

    ColumnLayout {
        anchors.fill: parent
        anchors.margins: 16
        spacing: 12

        // Back Header
        RowLayout {
            Layout.fillWidth: true
            Layout.maximumWidth: 640
            Layout.alignment: Qt.AlignHCenter
            spacing: 10

            Button {
                text: "←"
                flat: true
                font.pixelSize: 18
                onClicked: contactsRoot.backRequested()
            }
            Text {
                text: "Contacts"
                font.family: "Inter"
                font.pixelSize: 20
                font.bold: true
                color: inkPrimary
                Layout.fillWidth: true
            }
            Button {
                text: "↻"
                flat: true
                onClicked: telefamBridge.loadContacts(true)
            }
        }

        // Category Strip
        Flickable {
            Layout.fillWidth: true
            Layout.maximumWidth: 640
            Layout.alignment: Qt.AlignHCenter
            Layout.preferredHeight: 68
            contentWidth: catRow.implicitWidth
            clip: true

            Row {
                id: catRow
                spacing: 10

                Repeater {
                    model: [
                        { key: "ALL", label: "All", icon: "👥", comingSoon: false },
                        { key: "FOLLOWERS", label: "Followers", icon: "☆", comingSoon: false },
                        { key: "FOLLOWING", label: "Following", icon: "👤", comingSoon: false },
                        { key: "GROUPS", label: "Groups", icon: "👥", comingSoon: true },
                        { key: "CHANNELS", label: "Channels", icon: "➤", comingSoon: true }
                    ]
                    delegate: Button {
                        readonly property bool isSelected: !modelData.comingSoon && telefamBridge.contactsTab === modelData.key
                        width: 88
                        height: 62
                        background: Rectangle {
                            radius: 14
                            color: isSelected ? crimson : cardSurface
                            border.color: isSelected ? crimson : borderStroke
                            border.width: 1
                        }
                        contentItem: Column {
                            anchors.centerIn: parent
                            spacing: 4
                            Text {
                                anchors.horizontalCenter: parent.horizontalCenter
                                text: modelData.icon
                                color: isSelected ? "#FFFFFF" : inkPrimary
                                font.pixelSize: 16
                            }
                            Text {
                                anchors.horizontalCenter: parent.horizontalCenter
                                text: modelData.label
                                font.family: "Inter"
                                font.pixelSize: 12
                                font.bold: isSelected
                                color: isSelected ? "#FFFFFF" : inkPrimary
                            }
                        }
                        onClicked: {
                            if (modelData.comingSoon) {
                                contactsRoot.openComingSoonRequested(modelData.label)
                            } else {
                                telefamBridge.setContactsTab(modelData.key)
                            }
                        }
                    }
                }
            }
        }

        // Search + Filter Row
        RowLayout {
            Layout.fillWidth: true
            Layout.maximumWidth: 640
            Layout.alignment: Qt.AlignHCenter
            spacing: 10

            TextField {
                id: searchBox
                Layout.fillWidth: true
                Layout.preferredHeight: 46
                placeholderText: "Search users, groups or channels..."
                text: telefamBridge.contactsSearch
                font.family: "Inter"
                color: inkPrimary
                background: Rectangle {
                    radius: 23
                    color: cardSurface
                    border.color: borderStroke
                    border.width: 1
                }
                onTextChanged: telefamBridge.setContactsSearch(text)
            }

            Button {
                Layout.preferredWidth: 46
                Layout.preferredHeight: 46
                text: "Filter"
                background: Rectangle {
                    radius: 23
                    color: cardSurface
                    border.color: (telefamBridge.contactsCountryFilter.length > 0 || telefamBridge.contactsRelationshipFilter.length > 0) ? crimson : borderStroke
                    border.width: 1
                }
                contentItem: Text {
                    text: "≡"
                    font.pixelSize: 18
                    color: (telefamBridge.contactsCountryFilter.length > 0 || telefamBridge.contactsRelationshipFilter.length > 0) ? crimson : inkPrimary
                    horizontalAlignment: Text.AlignHCenter
                    verticalAlignment: Text.AlignVCenter
                }
                onClicked: filterDialog.open()
            }
        }

        // Discover People + Sort
        RowLayout {
            Layout.fillWidth: true
            Layout.maximumWidth: 640
            Layout.alignment: Qt.AlignHCenter

            Text {
                text: "Discover People"
                font.family: "Inter"
                font.pixelSize: 18
                font.bold: true
                color: inkPrimary
                Layout.fillWidth: true
            }

            ComboBox {
                id: sortBox
                model: ["Default", "Mutuals", "Nearby Country", "Newest"]
                currentIndex: {
                    if (telefamBridge.contactsSort === "MUTUALS") return 1
                    if (telefamBridge.contactsSort === "COUNTRY") return 2
                    if (telefamBridge.contactsSort === "NEWEST") return 3
                    return 0
                }
                onActivated: (idx) => {
                    const keys = ["DEFAULT", "MUTUALS", "COUNTRY", "NEWEST"]
                    telefamBridge.setContactsSort(keys[idx])
                }
            }
        }

        // Offline Banner
        Rectangle {
            visible: telefamBridge.contactsOffline && telefamBridge.contactsList.length > 0
            Layout.fillWidth: true
            Layout.maximumWidth: 640
            Layout.alignment: Qt.AlignHCenter
            Layout.preferredHeight: 42
            radius: 12
            color: chipSurface
            border.color: borderStroke

            RowLayout {
                anchors.fill: parent
                anchors.margins: 10
                Text {
                    text: "No internet, try again"
                    color: inkSubtle
                    font.family: "Inter"
                    Layout.fillWidth: true
                }
                Button {
                    text: "Retry"
                    flat: true
                    onClicked: telefamBridge.loadContacts(true)
                }
            }
        }

        // Error Banner
        Rectangle {
            visible: telefamBridge.contactsError.length > 0
            Layout.fillWidth: true
            Layout.maximumWidth: 640
            Layout.alignment: Qt.AlignHCenter
            Layout.preferredHeight: 42
            radius: 12
            color: Qt.rgba(crimson.r, crimson.g, crimson.b, 0.14)

            RowLayout {
                anchors.fill: parent
                anchors.margins: 10
                Text {
                    text: telefamBridge.contactsError
                    color: crimson
                    font.family: "Inter"
                    Layout.fillWidth: true
                }
                Button {
                    text: "×"
                    flat: true
                    onClicked: telefamBridge.dismissContactsError()
                }
            }
        }

        // Contacts List / Skeleton / Empty
        Item {
            Layout.fillWidth: true
            Layout.fillHeight: true
            Layout.maximumWidth: 640
            Layout.alignment: Qt.AlignHCenter

            // Skeleton loading
            Column {
                anchors.fill: parent
                spacing: 14
                visible: telefamBridge.contactsLoading && telefamBridge.contactsList.length === 0
                Repeater {
                    model: 7
                    RowLayout {
                        width: parent.width
                        spacing: 12
                        Rectangle { width: 48; height: 48; radius: 24; color: chipSurface }
                        Column {
                            Layout.fillWidth: true
                            spacing: 6
                            Rectangle { width: 150; height: 14; radius: 6; color: chipSurface }
                            Rectangle { width: 96; height: 11; radius: 6; color: chipSurface }
                        }
                        Rectangle { width: 104; height: 36; radius: 13; color: chipSurface }
                    }
                }
            }

            // Empty / Offline Empty State
            Column {
                anchors.centerIn: parent
                spacing: 12
                visible: !telefamBridge.contactsLoading && telefamBridge.contactsList.length === 0

                Text {
                    anchors.horizontalCenter: parent.horizontalCenter
                    text: telefamBridge.contactsOffline ? "No internet, try again" : "No contacts found"
                    font.family: "Inter"
                    font.pixelSize: 15
                    color: inkPrimary
                }
                Button {
                    anchors.horizontalCenter: parent.horizontalCenter
                    visible: telefamBridge.contactsOffline || telefamBridge.contactsError.length > 0
                    text: "Retry"
                    onClicked: telefamBridge.loadContacts(true)
                }
            }

            ListView {
                id: contactsListView
                anchors.fill: parent
                clip: true
                spacing: 12
                visible: telefamBridge.contactsList.length > 0
                model: telefamBridge.contactsList

                onAtYEndChanged: {
                    if (atYEnd && telefamBridge.contactsHasMore && !telefamBridge.contactsLoadingMore) {
                        telefamBridge.loadMoreContacts()
                    }
                }

                delegate: RowLayout {
                    width: contactsListView.width
                    spacing: 12
                    // Note: Row itself intentionally performs NO profile navigation yet.

                    Rectangle {
                        width: 48
                        height: 48
                        radius: 24
                        color: crimson
                        clip: true

                        Text {
                            anchors.centerIn: parent
                            text: (modelData.displayName || "T").slice(0, 1).toUpperCase()
                            color: "#FFFFFF"
                            font.family: "Inter"
                            font.pixelSize: 18
                            font.bold: true
                        }
                        Image {
                            anchors.fill: parent
                            fillMode: Image.PreserveAspectCrop
                            source: modelData.avatarUrl || ""
                            visible: status === Image.Ready
                        }
                    }

                    Column {
                        Layout.fillWidth: true
                        spacing: 2
                        Text {
                            width: parent.width
                            text: modelData.displayName || ""
                            font.family: "Inter"
                            font.pixelSize: 15
                            font.bold: true
                            color: inkPrimary
                            elide: Text.ElideRight
                        }
                        Text {
                            width: parent.width
                            text: "@" + (modelData.handle || "")
                            font.family: "Inter"
                            font.pixelSize: 13
                            color: inkSubtle
                            elide: Text.ElideRight
                        }
                    }

                    Button {
                        readonly property string rel: modelData.relationship || "NONE"
                        Layout.preferredHeight: 38
                        Layout.minimumWidth: 108
                        background: Rectangle {
                            radius: 14
                            color: rel === "FRIENDS" ? friendsGreen : (rel === "FOLLOWING" ? cardSurface : crimson)
                            border.color: rel === "FOLLOWING" ? borderStroke : "transparent"
                            border.width: rel === "FOLLOWING" ? 1 : 0
                        }
                        contentItem: Text {
                            text: rel === "FRIENDS" ? "Friends" : (rel === "FOLLOWING" ? "Following" : (rel === "FOLLOW_BACK" ? "Follow Back" : "Follow"))
                            font.family: "Inter"
                            font.pixelSize: 13
                            font.bold: true
                            color: rel === "FOLLOWING" ? inkPrimary : "#FFFFFF"
                            horizontalAlignment: Text.AlignHCenter
                            verticalAlignment: Text.AlignVCenter
                        }
                        onClicked: telefamBridge.toggleContactFollow(modelData.id)
                    }
                }
            }
        }
    }

    Dialog {
        id: filterDialog
        modal: true
        anchors.centerIn: parent
        title: "Filter"
        width: 340

        property string draftCountry: telefamBridge.contactsCountryFilter
        property string draftRel: telefamBridge.contactsRelationshipFilter

        ColumnLayout {
            anchors.fill: parent
            spacing: 12

            Text { text: "Relationship"; font.family: "Inter"; font.bold: true; color: inkPrimary }
            ComboBox {
                Layout.fillWidth: true
                model: ["All", "Follow", "Follow Back", "Following", "Friends"]
                onActivated: (idx) => {
                    const vals = ["", "NONE", "FOLLOW_BACK", "FOLLOWING", "FRIENDS"]
                    filterDialog.draftRel = vals[idx]
                }
            }

            Text { text: "Country"; font.family: "Inter"; font.bold: true; color: inkPrimary }
            ComboBox {
                Layout.fillWidth: true
                model: {
                    let list = ["All"]
                    const arr = telefamBridge.contactsCountries
                    for (let i = 0; i < arr.length; i++) {
                        list.push(arr[i].name)
                    }
                    return list
                }
                onActivated: (idx) => {
                    if (idx === 0) {
                        filterDialog.draftCountry = ""
                    } else {
                        filterDialog.draftCountry = telefamBridge.contactsCountries[idx - 1].iso
                    }
                }
            }

            RowLayout {
                Layout.fillWidth: true
                Button {
                    text: "Reset"
                    Layout.fillWidth: true
                    onClicked: {
                        filterDialog.draftCountry = ""
                        filterDialog.draftRel = ""
                        telefamBridge.applyContactsFilter("", "")
                        filterDialog.close()
                    }
                }
                Button {
                    text: "Apply"
                    Layout.fillWidth: true
                    onClicked: {
                        telefamBridge.applyContactsFilter(filterDialog.draftCountry, filterDialog.draftRel)
                        filterDialog.close()
                    }
                }
            }
        }
    }
}
