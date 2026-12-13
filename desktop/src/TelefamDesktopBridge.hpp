#ifndef TELEFAM_DESKTOP_BRIDGE_HPP
#define TELEFAM_DESKTOP_BRIDGE_HPP

#include <QNetworkAccessManager>
#include <QNetworkReply>
#include <QObject>
#include <QSslCertificate>
#include <QString>
#include <QStringList>
#include <QTimer>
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

    Q_INVOKABLE void updatePhone(const QString& isoCountry, const QString& dialCode, const QString& rawNumber);
    Q_INVOKABLE void requestOtp(const QString& isoCountry, const QString& dialCode, const QString& rawNumber);
    Q_INVOKABLE void verifyOtp(const QString& isoCountry, const QString& dialCode, const QString& rawNumber, const QString& code);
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

    QNetworkAccessManager nam_;
    QTimer countdown_timer_;
    QTimer sync_retry_timer_;
    QString device_id_;
    QString device_hmac_key_;
    QString access_token_;
    QString refresh_token_;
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
};

#endif // TELEFAM_DESKTOP_BRIDGE_HPP
