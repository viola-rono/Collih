#ifndef TELEFAM_DESKTOP_BRIDGE_HPP
#define TELEFAM_DESKTOP_BRIDGE_HPP

#include <QNetworkAccessManager>
#include <QNetworkReply>
#include <QObject>
#include <QSslCertificate>
#include <QString>
#include <QStringList>
#include <QTcpServer>
#include <QTimer>
#include <QVariantList>
#include <functional>

class TelefamDesktopBridge : public QObject {
    Q_OBJECT
    Q_PROPERTY(bool deviceBlocked READ deviceBlocked CONSTANT)
    Q_PROPERTY(bool isAuthenticated READ isAuthenticated NOTIFY sessionChanged)
    Q_PROPERTY(QString formattedPhone READ formattedPhone NOTIFY phoneStateChanged)
    Q_PROPERTY(bool isPhoneValid READ isPhoneValid NOTIFY phoneStateChanged)
    Q_PROPERTY(int resendSeconds READ resendSeconds NOTIFY countdownChanged)
    Q_PROPERTY(QString statusBanner READ statusBanner NOTIFY statusBannerChanged)

    // Owner Profile properties
    Q_PROPERTY(QString displayName READ displayName NOTIFY profileChanged)
    Q_PROPERTY(QString handle READ handle NOTIFY profileChanged)
    Q_PROPERTY(QString bio READ bio NOTIFY profileChanged)
    Q_PROPERTY(QString dateOfBirth READ dateOfBirth NOTIFY profileChanged)
    Q_PROPERTY(QString gender READ gender NOTIFY profileChanged)
    Q_PROPERTY(QString countryIso READ countryIso NOTIFY profileChanged)
    Q_PROPERTY(QString authProvider READ authProvider NOTIFY profileChanged)
    Q_PROPERTY(bool phoneVerified READ phoneVerified NOTIFY profileChanged)
    Q_PROPERTY(bool requiresPhoneVerification READ requiresPhoneVerification NOTIFY profileChanged)
    Q_PROPERTY(QString avatarUrl READ avatarUrl NOTIFY profileChanged)
    Q_PROPERTY(QStringList backgroundUrls READ backgroundUrls NOTIFY profileChanged)
    Q_PROPERTY(int uploadProgress READ uploadProgress NOTIFY uploadStateChanged)
    Q_PROPERTY(bool uploadFailed READ uploadFailed NOTIFY uploadStateChanged)
    Q_PROPERTY(int pendingSyncCount READ pendingSyncCount NOTIFY uploadStateChanged)

    // Contacts Discovery properties
    Q_PROPERTY(QVariantList contactsList READ contactsList NOTIFY contactsChanged)
    Q_PROPERTY(QVariantList contactsCountries READ contactsCountries NOTIFY contactsChanged)
    Q_PROPERTY(bool contactsLoading READ contactsLoading NOTIFY contactsChanged)
    Q_PROPERTY(bool contactsLoadingMore READ contactsLoadingMore NOTIFY contactsChanged)
    Q_PROPERTY(bool contactsHasMore READ contactsHasMore NOTIFY contactsChanged)
    Q_PROPERTY(bool contactsOffline READ contactsOffline NOTIFY contactsChanged)
    Q_PROPERTY(QString contactsError READ contactsError NOTIFY contactsChanged)
    Q_PROPERTY(QString contactsTab READ contactsTab NOTIFY contactsChanged)
    Q_PROPERTY(QString contactsSearch READ contactsSearch NOTIFY contactsChanged)
    Q_PROPERTY(QString contactsCountryFilter READ contactsCountryFilter NOTIFY contactsChanged)
    Q_PROPERTY(QString contactsRelationshipFilter READ contactsRelationshipFilter NOTIFY contactsChanged)
    Q_PROPERTY(QString contactsSort READ contactsSort NOTIFY contactsChanged)

public:
    explicit TelefamDesktopBridge(QObject* parent = nullptr);

    bool deviceBlocked() const;
    bool isAuthenticated() const { return authenticated_; }
    QString formattedPhone() const { return formatted_phone_; }
    bool isPhoneValid() const { return phone_valid_; }
    int resendSeconds() const { return resend_seconds_; }
    QString statusBanner() const { return status_banner_; }

    QString displayName() const { return display_name_; }
    QString handle() const { return handle_; }
    QString bio() const { return bio_; }
    QString dateOfBirth() const { return date_of_birth_; }
    QString gender() const { return gender_; }
    QString countryIso() const { return country_iso_; }
    QString authProvider() const { return auth_provider_; }
    bool phoneVerified() const { return phone_verified_; }
    bool requiresPhoneVerification() const { return requires_phone_verification_; }
    QString avatarUrl() const { return avatar_url_; }
    QStringList backgroundUrls() const { return background_urls_; }
    int uploadProgress() const { return upload_progress_; }
    bool uploadFailed() const { return upload_failed_; }
    int pendingSyncCount() const { return pending_sync_count_; }

    QVariantList contactsList() const { return contacts_list_; }
    QVariantList contactsCountries() const { return contacts_countries_; }
    bool contactsLoading() const { return contacts_loading_; }
    bool contactsLoadingMore() const { return contacts_loading_more_; }
    bool contactsHasMore() const { return contacts_has_more_; }
    bool contactsOffline() const { return contacts_offline_; }
    QString contactsError() const { return contacts_error_; }
    QString contactsTab() const { return contacts_tab_; }
    QString contactsSearch() const { return contacts_search_; }
    QString contactsCountryFilter() const { return contacts_country_filter_; }
    QString contactsRelationshipFilter() const { return contacts_relationship_filter_; }
    QString contactsSort() const { return contacts_sort_; }

    Q_INVOKABLE void updatePhone(const QString& isoCountry, const QString& dialCode, const QString& rawNumber);
    Q_INVOKABLE void requestOtp(const QString& isoCountry, const QString& dialCode, const QString& rawNumber);
    Q_INVOKABLE void verifyOtp(const QString& isoCountry, const QString& dialCode, const QString& rawNumber, const QString& code);
    Q_INVOKABLE void startGoogleSignIn(const QString& isoCountry = QString());
    Q_INVOKABLE void signInWithGoogleIdToken(const QString& googleIdToken, const QString& isoCountry = QString());
    Q_INVOKABLE void fetchProfile();
    Q_INVOKABLE void saveProfileEdit(
        const QString& displayName,
        const QString& handle,
        const QString& bio,
        const QString& dobIso,
        const QString& gender,
        const QString& countryIso
    );
    Q_INVOKABLE void uploadSanitizedMedia(
        const QString& fileUrlOrPath,
        bool isAvatar,
        int slotIndex,
        double cropLeft,
        double cropTop,
        double cropRight,
        double cropBottom
    );
    Q_INVOKABLE void deleteBackgroundSlot(int slotIndex);
    Q_INVOKABLE void requestPhoneLinkOtp(const QString& isoCountry, const QString& dialCode, const QString& rawNumber);
    Q_INVOKABLE void verifyPhoneLinkOtp(const QString& isoCountry, const QString& dialCode, const QString& rawNumber, const QString& code);
    Q_INVOKABLE void retryPendingSync();
    Q_INVOKABLE bool isValidAge13Plus(const QString& dobIso) const;
    Q_INVOKABLE void loadContacts(bool forceRefresh = false);
    Q_INVOKABLE void loadMoreContacts();
    Q_INVOKABLE void setContactsTab(const QString& tab);
    Q_INVOKABLE void setContactsSearch(const QString& query);
    Q_INVOKABLE void applyContactsFilter(const QString& countryIso, const QString& relationship);
    Q_INVOKABLE void setContactsSort(const QString& sort);
    Q_INVOKABLE void toggleContactFollow(const QString& targetUserId);
    Q_INVOKABLE void dismissContactsError();
    Q_INVOKABLE void logout();

signals:
    void sessionChanged();
    void phoneStateChanged();
    void countdownChanged();
    void statusBannerChanged();
    void otpRequested();
    void profileChanged();
    void uploadStateChanged();
    void profileSaved();
    void phoneLinkOtpRequested();
    void phoneLinkVerified();
    void contactsChanged();

private:
    QString computeSignature(const QString& method, const QString& path, qint64 ts, const QString& nonce, const QByteArray& body) const;
    bool verifyPinnedCertificate(QNetworkReply* reply) const;
    void attachPinningHandlers(QNetworkReply* reply);
    void bootstrapDeviceKey(const std::function<void(bool)>& onReady);
    QNetworkRequest buildSignedRequest(const QString& method, const QString& path, const QByteArray& body, const QString& contentType = "application/json", int riskSignal = 0) const;
    void applyUserJson(const QJsonObject& userObj);
    void persistProfileSettings() const;
    void loadProfileSettings();
    void startCountdown(int seconds);
    void enqueueOfflineSync(const QString& kind, const QString& filePath, int slotIndex, const QByteArray& jsonPayload);
    void flushOfflineQueue();
    void fetchContactsPage(int page, bool forceRefresh);
    void applyOfflineContactsCache();
    void updateCachedContactRelationship(const QString& targetUserId, const QString& relationship, int mutualCount = -1);
    void flushPendingFollowQueue(const std::function<void()>& onDone = nullptr);

    QString firebaseWebApiKey() const;
    void exchangeFirebaseIdToken(const QString& firebaseIdToken, const QString& suggestedCountryIso);
    void sendFirebaseVerificationCode(const QString& e164Phone, const std::function<void(bool ok, const QString& sessionInfo, const QString& errMsg)>& onDone);
    void completeGoogleOAuthCode(const QString& authCode, const QString& redirectUri, const QString& codeVerifier, const QString& clientId, const QString& isoCountry);

    QNetworkAccessManager nam_;
    QTcpServer* oauth_server_ = nullptr;
    QTimer countdown_timer_;
    QTimer sync_retry_timer_;
    QTimer contacts_hourly_timer_;
    QTimer contacts_search_debounce_;
    QString device_id_;
    QString device_hmac_key_;
    QString access_token_;
    QString refresh_token_;
    QString firebase_id_token_;
    QString firebase_verification_session_;
    QString firebase_challenge_session_;
    QString formatted_phone_;
    bool phone_valid_ = false;
    bool authenticated_ = false;
    int resend_seconds_ = 0;
    QString status_banner_;
    bool device_blocked_ = false;

    QString display_name_ = "Telefam User";
    QString handle_ = "tele100001";
    QString bio_;
    QString date_of_birth_;
    QString gender_ = "PREFER_NOT_TO_SAY";
    QString country_iso_ = "KE";
    QString auth_provider_ = "PHONE";
    bool phone_verified_ = false;
    bool requires_phone_verification_ = false;
    QString avatar_url_;
    QStringList background_urls_;
    int upload_progress_ = 0;
    bool upload_failed_ = false;
    int pending_sync_count_ = 0;

    QVariantList contacts_list_;
    QVariantList contacts_countries_;
    bool contacts_loading_ = false;
    bool contacts_loading_more_ = false;
    bool contacts_has_more_ = false;
    int contacts_next_page_ = 0;
    bool contacts_offline_ = false;
    QString contacts_error_;
    QString contacts_tab_ = "ALL";
    QString contacts_search_;
    QString contacts_country_filter_;
    QString contacts_relationship_filter_;
    QString contacts_sort_ = "DEFAULT";
    bool contacts_loaded_once_ = false;
    QSet<QString> contacts_mutating_ids_;
};

#endif // TELEFAM_DESKTOP_BRIDGE_HPP
