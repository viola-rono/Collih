#include "TelefamDesktopBridge.hpp"
#include "telefam_core.h"

#include <QBuffer>
#include <QCryptographicHash>
#include <QDate>
#include <QDateTime>
#include <QDesktopServices>
#include <QDir>
#include <QFile>
#include <QImage>
#include <QImageReader>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QLocale>
#include <QNetworkRequest>
#include <QRegularExpression>
#include <QSet>
#include <QSettings>
#include <QSslConfiguration>
#include <QSslKey>
#include <QStandardPaths>
#include <QTcpSocket>
#include <QUrl>
#include <QUrlQuery>
#include <QUuid>

namespace {
const QSet<QByteArray>& pinnedSpkiHashes() {
    static const QSet<QByteArray> kPins = {
        QByteArrayLiteral("47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU="),
        QByteArrayLiteral("YLh1dUR9y6Kja30RrAn7JKnbQG/uEtLMkBgFF2Fuihg=")
    };
    return kPins;
}

bool isConnectivityError(QNetworkReply::NetworkError err) {
    return err == QNetworkReply::HostNotFoundError ||
           err == QNetworkReply::NetworkSessionFailedError ||
           err == QNetworkReply::TimeoutError ||
           err == QNetworkReply::ConnectionRefusedError;
}

QString resolveDesktopMediaUrl(const QString& raw) {
    if (raw.isEmpty()) return {};
    if (raw.startsWith("/api/")) {
        return QStringLiteral("https://api.telefam.company") + raw;
    }
    if (QFile::exists(raw)) {
        return QUrl::fromLocalFile(raw).toString();
    }
    return raw;
}

QString detectSafeImageFormat(const QByteArray& bytes) {
    if (bytes.size() < 12) return {};
    const QByteArray headLower = bytes.left(256).toLower();
    if (headLower.contains("<svg") || headLower.contains("<html") || headLower.contains("<?xml")) {
        return {};
    }
    const unsigned char* b = reinterpret_cast<const unsigned char*>(bytes.constData());
    if (b[0] == 0xFF && b[1] == 0xD8 && b[2] == 0xFF) return QStringLiteral("JPEG");
    if (b[0] == 0x89 && b[1] == 0x50 && b[2] == 0x4E && b[3] == 0x47) return QStringLiteral("PNG");
    if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' &&
        b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return QStringLiteral("WEBP");
    return {};
}
} // namespace

TelefamDesktopBridge::TelefamDesktopBridge(QObject* parent)
    : QObject(parent) {
    device_blocked_ = (telefam_evaluate_tamper_risk() != TELEFAM_RISK_NONE);

    QSettings settings("TelefamCompany", "TelefamDesktop");
    device_id_ = settings.value("device_id").toString();
    if (device_id_.isEmpty()) {
        device_id_ = "dsk_" + QUuid::createUuid().toString(QUuid::Id128);
        settings.setValue("device_id", device_id_);
    }
    device_hmac_key_ = settings.value("device_hmac_key").toString();
    access_token_ = settings.value("access_token").toString();
    refresh_token_ = settings.value("refresh_token").toString();
    firebase_id_token_ = settings.value("auth/firebase_id_token").toString();
    authenticated_ = !refresh_token_.isEmpty();

    loadProfileSettings();
    if (country_iso_.isEmpty()) {
        const QString territory = QLocale::territoryToCode(QLocale::system().territory());
        country_iso_ = territory.isEmpty() ? QStringLiteral("KE") : territory.toUpper();
    }

    countdown_timer_.setInterval(1000);
    connect(&countdown_timer_, &QTimer::timeout, this, [this]() {
        if (resend_seconds_ > 0) {
            resend_seconds_ -= 1;
            emit countdownChanged();
        }
        if (resend_seconds_ <= 0) {
            countdown_timer_.stop();
        }
    });

    sync_retry_timer_.setInterval(15000);
    connect(&sync_retry_timer_, &QTimer::timeout, this, [this]() {
        if (authenticated_ && pending_sync_count_ > 0 && !requires_phone_verification_) {
            flushOfflineQueue();
        }
        if (authenticated_) {
            flushPendingFollowQueue();
        }
    });
    sync_retry_timer_.start();

    contacts_hourly_timer_.setInterval(3600000);
    connect(&contacts_hourly_timer_, &QTimer::timeout, this, [this]() {
        if (authenticated_) {
            loadContacts(true);
        }
    });
    contacts_hourly_timer_.start();

    contacts_search_debounce_.setSingleShot(true);
    contacts_search_debounce_.setInterval(300);
    connect(&contacts_search_debounce_, &QTimer::timeout, this, [this]() {
        fetchContactsPage(0, false);
    });
}

bool TelefamDesktopBridge::deviceBlocked() const {
    return device_blocked_;
}

void TelefamDesktopBridge::updatePhone(const QString& isoCountry, const QString& dialCode, const QString& rawNumber) {
    char out[32] = {0};
    const QByteArray isoBytes = isoCountry.toUtf8();
    const QByteArray dialBytes = dialCode.toUtf8();
    const QByteArray rawBytes = rawNumber.toUtf8();
    const int valid = telefam_validate_and_format_phone(
        isoBytes.constData(),
        dialBytes.constData(),
        rawBytes.constData(),
        out,
        sizeof(out)
    );
    phone_valid_ = (valid == 1);
    formatted_phone_ = phone_valid_ ? QString::fromUtf8(out) : QString();
    status_banner_.clear();
    emit phoneStateChanged();
    emit statusBannerChanged();
}

bool TelefamDesktopBridge::verifyPinnedCertificate(QNetworkReply* reply) const {
    const auto chain = reply->sslConfiguration().peerCertificateChain();
    for (const QSslCertificate& cert : chain) {
        const QByteArray spkiDer = cert.publicKey().toDer();
        if (spkiDer.isEmpty()) continue;
        const QByteArray hashBase64 = QCryptographicHash::hash(spkiDer, QCryptographicHash::Sha256).toBase64();
        if (pinnedSpkiHashes().contains(hashBase64)) {
            return true;
        }
    }
    return false;
}

void TelefamDesktopBridge::attachPinningHandlers(QNetworkReply* reply) {
    connect(reply, &QNetworkReply::sslErrors, this, [reply](const QList<QSslError>&) {
        reply->abort();
    });
    connect(reply, &QNetworkReply::encrypted, this, [this, reply]() {
        if (!verifyPinnedCertificate(reply)) {
            reply->abort();
        }
    });
}

void TelefamDesktopBridge::bootstrapDeviceKey(const std::function<void(bool)>& onReady) {
    if (!device_hmac_key_.isEmpty()) {
        onReady(true);
        return;
    }

    const uint32_t tamperFlags = telefam_evaluate_tamper_risk();
    if (tamperFlags != TELEFAM_RISK_NONE) {
        device_blocked_ = true;
        onReady(false);
        return;
    }

    QJsonObject payload{
        {"deviceId", device_id_},
        {"platform", "desktop"}
    };
    const QByteArray body = QJsonDocument(payload).toJson(QJsonDocument::Compact);
    const QString nonce = QUuid::createUuid().toString(QUuid::Id128);

    QNetworkRequest req(QUrl("https://api.telefam.company/api/v1/security/device-key"));
    req.setHeader(QNetworkRequest::ContentTypeHeader, "application/json");
    req.setRawHeader("X-Telefam-Nonce", nonce.toUtf8());
    req.setRawHeader("X-Telefam-Tamper-Flags", QByteArray::number(tamperFlags));
    req.setRawHeader("X-Telefam-Attestation", "");

    QNetworkReply* reply = nam_.post(req, body);
    attachPinningHandlers(reply);
    connect(reply, &QNetworkReply::finished, this, [this, reply, onReady]() {
        reply->deleteLater();
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (reply->error() != QNetworkReply::NoError && isConnectivityError(reply->error())) {
            status_banner_ = "No internet, try again";
            emit statusBannerChanged();
            onReady(false);
            return;
        }
        if (status >= 200 && status < 300) {
            const auto doc = QJsonDocument::fromJson(reply->readAll()).object();
            const QString keyHex = doc.value("deviceKeyHex").toString();
            if (!keyHex.isEmpty()) {
                device_hmac_key_ = keyHex;
                QSettings settings("TelefamCompany", "TelefamDesktop");
                settings.setValue("device_hmac_key", device_hmac_key_);
                onReady(true);
                return;
            }
        }
        status_banner_ = "Error has occurred, try again";
        emit statusBannerChanged();
        onReady(false);
    });
}

QString TelefamDesktopBridge::computeSignature(
    const QString& method,
    const QString& path,
    qint64 ts,
    const QString& nonce,
    const QByteArray& body
) const {
    const QString signingPath = path.section('?', 0, 0);
    const QByteArray bodyHash = QCryptographicHash::hash(body, QCryptographicHash::Sha256).toHex();
    const QString canonical = QString("%1\n%2\n%3\n%4\n%5\n%6")
        .arg(method, signingPath)
        .arg(ts)
        .arg(nonce, device_id_, QString::fromUtf8(bodyHash));

    const QByteArray keyBytes = device_hmac_key_.toUtf8();
    const QByteArray msgBytes = canonical.toUtf8();
    char hex[65] = {0};
    if (telefam_hmac_sha256_hex(
            reinterpret_cast<const uint8_t*>(keyBytes.constData()),
            static_cast<size_t>(keyBytes.size()),
            reinterpret_cast<const uint8_t*>(msgBytes.constData()),
            static_cast<size_t>(msgBytes.size()),
            hex,
            sizeof(hex)) == 1) {
        return QString::fromUtf8(hex);
    }
    return {};
}

QNetworkRequest TelefamDesktopBridge::buildSignedRequest(
    const QString& method,
    const QString& path,
    const QByteArray& body,
    const QString& contentType,
    int riskSignal
) const {
    const QString nonce = QUuid::createUuid().toString(QUuid::Id128);
    const qint64 ts = QDateTime::currentSecsSinceEpoch();
    const uint32_t tamperFlags = telefam_evaluate_tamper_risk();

    QNetworkRequest req(QUrl("https://api.telefam.company" + path));
    req.setHeader(QNetworkRequest::ContentTypeHeader, contentType);
    req.setRawHeader("X-Telefam-Device-Id", device_id_.toUtf8());
    req.setRawHeader("X-Telefam-Timestamp", QByteArray::number(ts));
    req.setRawHeader("X-Telefam-Nonce", nonce.toUtf8());
    req.setRawHeader("X-Telefam-Platform", "desktop");
    req.setRawHeader("X-Telefam-Tamper-Flags", QByteArray::number(tamperFlags));
    req.setRawHeader("X-Telefam-Attestation", "");
    req.setRawHeader("X-Telefam-Signature", computeSignature(method, path, ts, nonce, body).toUtf8());
    if (riskSignal != 0) {
        req.setRawHeader("X-Telefam-Risk-Signal", QByteArray::number(riskSignal));
    }
    if (!access_token_.isEmpty()) {
        req.setRawHeader("Authorization", "Bearer " + access_token_.toUtf8());
    }
    return req;
}

void TelefamDesktopBridge::startCountdown(int seconds) {
    resend_seconds_ = qMax(0, seconds);
    emit countdownChanged();
    if (resend_seconds_ > 0) {
        countdown_timer_.start();
    } else {
        countdown_timer_.stop();
    }
}

void TelefamDesktopBridge::applyUserJson(const QJsonObject& userObj) {
    if (userObj.isEmpty()) return;
    display_name_ = userObj.value("displayName").toString(display_name_);
    handle_ = userObj.value("handle").toString(handle_);
    bio_ = userObj.value("bio").toString("");
    date_of_birth_ = userObj.value("dateOfBirth").toString("");
    gender_ = userObj.value("gender").toString("PREFER_NOT_TO_SAY");
    country_iso_ = userObj.value("countryIso").toString(country_iso_);
    auth_provider_ = userObj.value("authProvider").toString(auth_provider_);
    phone_verified_ = userObj.value("phoneVerified").toBool(phone_verified_);
    requires_phone_verification_ = userObj.value("requiresPhoneVerification").toBool(false);
    avatar_url_ = resolveDesktopMediaUrl(userObj.value("avatarUrl").toString(""));
    background_urls_.clear();
    const QJsonArray arr = userObj.value("backgroundUrls").toArray();
    for (const auto& item : arr) {
        const QString u = resolveDesktopMediaUrl(item.toString());
        if (!u.isEmpty()) background_urls_.append(u);
    }
    persistProfileSettings();
    emit profileChanged();
}

void TelefamDesktopBridge::persistProfileSettings() const {
    QSettings settings("TelefamCompany", "TelefamDesktop");
    settings.setValue("profile/display_name", display_name_);
    settings.setValue("profile/handle", handle_);
    settings.setValue("profile/bio", bio_);
    settings.setValue("profile/dob", date_of_birth_);
    settings.setValue("profile/gender", gender_);
    settings.setValue("profile/country_iso", country_iso_);
    settings.setValue("profile/auth_provider", auth_provider_);
    settings.setValue("profile/phone_verified", phone_verified_);
    settings.setValue("profile/requires_phone_verify", requires_phone_verification_);
    settings.setValue("profile/avatar_url", avatar_url_);
    settings.setValue("profile/background_urls", background_urls_);
}

void TelefamDesktopBridge::loadProfileSettings() {
    QSettings settings("TelefamCompany", "TelefamDesktop");
    display_name_ = settings.value("profile/display_name", "Telefam User").toString();
    handle_ = settings.value("profile/handle", "tele100001").toString();
    bio_ = settings.value("profile/bio", "").toString();
    date_of_birth_ = settings.value("profile/dob", "").toString();
    gender_ = settings.value("profile/gender", "PREFER_NOT_TO_SAY").toString();
    country_iso_ = settings.value("profile/country_iso", "KE").toString();
    auth_provider_ = settings.value("profile/auth_provider", "PHONE").toString();
    phone_verified_ = settings.value("profile/phone_verified", false).toBool();
    requires_phone_verification_ = settings.value("profile/requires_phone_verify", false).toBool();
    avatar_url_ = settings.value("profile/avatar_url", "").toString();
    background_urls_ = settings.value("profile/background_urls").toStringList();
    pending_sync_count_ = settings.value("profile/pending_queue").toStringList().size();
}

bool TelefamDesktopBridge::isValidAge13Plus(const QString& dobIso) const {
    const QDate dob = QDate::fromString(dobIso.trimmed(), Qt::ISODate);
    if (!dob.isValid()) return false;
    const QDate today = QDate::currentDate();
    int age = today.year() - dob.year();
    if (today.month() < dob.month() || (today.month() == dob.month() && today.day() < dob.day())) {
        age -= 1;
    }
    return age >= 13 && age <= 120;
}

QString TelefamDesktopBridge::firebaseWebApiKey() const {
    return qEnvironmentVariable("TELEFAM_FIREBASE_WEB_API_KEY").trimmed();
}

void TelefamDesktopBridge::sendFirebaseVerificationCode(
    const QString& e164Phone,
    const std::function<void(bool ok, const QString& sessionInfo, const QString& errMsg)>& onDone
) {
    const QString apiKey = firebaseWebApiKey();
    if (apiKey.isEmpty()) {
        onDone(false, QString(), QStringLiteral("Error has occurred, try again"));
        return;
    }

    QNetworkRequest req(QUrl(QStringLiteral("https://identitytoolkit.googleapis.com/v1/accounts:sendVerificationCode?key=") + apiKey));
    req.setHeader(QNetworkRequest::ContentTypeHeader, "application/json");
    const QByteArray body = QJsonDocument(QJsonObject{{"phoneNumber", e164Phone}}).toJson(QJsonDocument::Compact);

    QNetworkReply* reply = nam_.post(req, body);
    connect(reply, &QNetworkReply::finished, this, [reply, onDone]() {
        reply->deleteLater();
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (reply->error() != QNetworkReply::NoError && isConnectivityError(reply->error())) {
            onDone(false, QString(), QStringLiteral("No internet, try again"));
            return;
        }
        if (status >= 200 && status < 300) {
            const QJsonObject obj = QJsonDocument::fromJson(reply->readAll()).object();
            const QString sessionInfo = obj.value("sessionInfo").toString();
            if (!sessionInfo.isEmpty()) {
                onDone(true, sessionInfo, QString());
                return;
            }
        }
        onDone(false, QString(), QStringLiteral("Error has occurred, try again"));
    });
}

void TelefamDesktopBridge::exchangeFirebaseIdToken(const QString& firebaseIdToken, const QString& suggestedCountryIso) {
    if (device_blocked_ || firebaseIdToken.trimmed().isEmpty()) {
        status_banner_ = "Error has occurred, try again";
        emit statusBannerChanged();
        return;
    }

    bootstrapDeviceKey([this, firebaseIdToken, suggestedCountryIso](bool ready) {
        if (!ready) return;

        const QString effectiveIso = suggestedCountryIso.trimmed().isEmpty()
            ? country_iso_
            : suggestedCountryIso.trimmed().toUpper();

        QJsonObject payload{
            {"firebaseIdToken", firebaseIdToken},
            {"suggestedCountryIso", effectiveIso}
        };
        const QByteArray body = QJsonDocument(payload).toJson(QJsonDocument::Compact);
        const QNetworkRequest req = buildSignedRequest("POST", "/api/v1/auth/firebase", body);

        QNetworkReply* reply = nam_.post(req, body);
        attachPinningHandlers(reply);
        connect(reply, &QNetworkReply::finished, this, [this, reply, firebaseIdToken]() {
            reply->deleteLater();
            const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
            if (reply->error() != QNetworkReply::NoError && isConnectivityError(reply->error())) {
                status_banner_ = "No internet, try again";
                emit statusBannerChanged();
                return;
            }
            if (status >= 200 && status < 300) {
                const auto doc = QJsonDocument::fromJson(reply->readAll()).object();
                access_token_ = doc.value("accessToken").toString();
                refresh_token_ = doc.value("refreshToken").toString();
                firebase_id_token_ = firebaseIdToken;
                firebase_verification_session_.clear();
                QSettings settings("TelefamCompany", "TelefamDesktop");
                settings.setValue("access_token", access_token_);
                settings.setValue("refresh_token", refresh_token_);
                settings.setValue("auth/firebase_id_token", firebase_id_token_);
                applyUserJson(doc.value("user").toObject());
                countdown_timer_.stop();
                status_banner_.clear();
                emit statusBannerChanged();
                authenticated_ = true;
                emit sessionChanged();
            } else {
                status_banner_ = "Error has occurred, try again";
                emit statusBannerChanged();
            }
        });
    });
}

void TelefamDesktopBridge::requestOtp(const QString& isoCountry, const QString& dialCode, const QString& rawNumber) {
    if (device_blocked_ || !phone_valid_) return;
    if (telefam_evaluate_tamper_risk() != TELEFAM_RISK_NONE) {
        device_blocked_ = true;
        return;
    }

    bootstrapDeviceKey([this, isoCountry, dialCode, rawNumber](bool ready) {
        if (!ready) return;

        QJsonObject payload{
            {"countryIso", isoCountry},
            {"dialCode", dialCode},
            {"phoneNumber", rawNumber}
        };
        const QByteArray body = QJsonDocument(payload).toJson(QJsonDocument::Compact);
        const QNetworkRequest req = buildSignedRequest("POST", "/api/v1/auth/firebase/otp/preflight", body);

        QNetworkReply* reply = nam_.post(req, body);
        attachPinningHandlers(reply);
        connect(reply, &QNetworkReply::finished, this, [this, reply]() {
            reply->deleteLater();
            const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
            if (reply->error() != QNetworkReply::NoError && isConnectivityError(reply->error())) {
                status_banner_ = "No internet, try again";
                emit statusBannerChanged();
                return;
            }
            if (status >= 200 && status < 300) {
                const QJsonObject preflight = QJsonDocument::fromJson(reply->readAll()).object();
                const QString e164 = preflight.value("formattedPhone").toString(formatted_phone_);
                const int cooldown = preflight.value("resendCooldownSeconds").toInt(30);
                sendFirebaseVerificationCode(e164, [this, e164, cooldown](bool ok, const QString& sessionInfo, const QString& errMsg) {
                    if (ok) {
                        firebase_verification_session_ = sessionInfo;
                        formatted_phone_ = e164;
                        emit phoneStateChanged();
                        status_banner_.clear();
                        emit statusBannerChanged();
                        startCountdown(cooldown);
                        emit otpRequested();
                    } else {
                        status_banner_ = errMsg;
                        emit statusBannerChanged();
                    }
                });
            } else {
                status_banner_ = "Error has occurred, try again";
                emit statusBannerChanged();
            }
        });
    });
}

void TelefamDesktopBridge::verifyOtp(
    const QString& isoCountry,
    const QString& dialCode,
    const QString& rawNumber,
    const QString& code
) {
    Q_UNUSED(dialCode);
    Q_UNUSED(rawNumber);
    if (device_blocked_ || code.length() != 6 || firebase_verification_session_.isEmpty()) return;
    if (telefam_evaluate_tamper_risk() != TELEFAM_RISK_NONE) {
        device_blocked_ = true;
        return;
    }

    const QString apiKey = firebaseWebApiKey();
    if (apiKey.isEmpty()) {
        status_banner_ = "Error has occurred, try again";
        emit statusBannerChanged();
        return;
    }

    QNetworkRequest req(QUrl(QStringLiteral("https://identitytoolkit.googleapis.com/v1/accounts:signInWithPhoneNumber?key=") + apiKey));
    req.setHeader(QNetworkRequest::ContentTypeHeader, "application/json");
    const QByteArray body = QJsonDocument(QJsonObject{
        {"sessionInfo", firebase_verification_session_},
        {"code", code}
    }).toJson(QJsonDocument::Compact);

    QNetworkReply* reply = nam_.post(req, body);
    connect(reply, &QNetworkReply::finished, this, [this, reply, isoCountry]() {
        reply->deleteLater();
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (reply->error() != QNetworkReply::NoError && isConnectivityError(reply->error())) {
            status_banner_ = "No internet, try again";
            emit statusBannerChanged();
            return;
        }
        if (status >= 200 && status < 300) {
            const QJsonObject obj = QJsonDocument::fromJson(reply->readAll()).object();
            const QString idToken = obj.value("idToken").toString();
            if (!idToken.isEmpty()) {
                exchangeFirebaseIdToken(idToken, isoCountry);
                return;
            }
        }
        status_banner_ = "Error has occurred, try again";
        emit statusBannerChanged();
    });
}

void TelefamDesktopBridge::signInWithGoogleIdToken(const QString& googleIdToken, const QString& isoCountry) {
    if (device_blocked_ || googleIdToken.trimmed().isEmpty()) return;
    const QString apiKey = firebaseWebApiKey();
    if (apiKey.isEmpty()) {
        status_banner_ = "Error has occurred, try again";
        emit statusBannerChanged();
        return;
    }

    QNetworkRequest req(QUrl(QStringLiteral("https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp?key=") + apiKey));
    req.setHeader(QNetworkRequest::ContentTypeHeader, "application/json");
    const QByteArray body = QJsonDocument(QJsonObject{
        {"postBody", QStringLiteral("id_token=%1&providerId=google.com").arg(googleIdToken)},
        {"requestUri", QStringLiteral("https://telefam.company")},
        {"returnIdpCredential", true},
        {"returnSecureToken", true}
    }).toJson(QJsonDocument::Compact);

    QNetworkReply* reply = nam_.post(req, body);
    connect(reply, &QNetworkReply::finished, this, [this, reply, isoCountry]() {
        reply->deleteLater();
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (reply->error() != QNetworkReply::NoError && isConnectivityError(reply->error())) {
            status_banner_ = "No internet, try again";
            emit statusBannerChanged();
            return;
        }
        if (status >= 200 && status < 300) {
            const QJsonObject obj = QJsonDocument::fromJson(reply->readAll()).object();
            const QString firebaseIdToken = obj.value("idToken").toString();
            if (!firebaseIdToken.isEmpty()) {
                exchangeFirebaseIdToken(firebaseIdToken, isoCountry);
                return;
            }
        }
        status_banner_ = "Error has occurred, try again";
        emit statusBannerChanged();
    });
}

void TelefamDesktopBridge::startGoogleSignIn(const QString& isoCountry) {
    if (device_blocked_) return;
    const QString clientId = qEnvironmentVariable("TELEFAM_GOOGLE_CLIENT_ID").trimmed();
    if (clientId.isEmpty() || firebaseWebApiKey().isEmpty()) {
        status_banner_ = "Error has occurred, try again";
        emit statusBannerChanged();
        return;
    }

    if (oauth_server_) {
        oauth_server_->close();
        oauth_server_->deleteLater();
        oauth_server_ = nullptr;
    }

    oauth_server_ = new QTcpServer(this);
    if (!oauth_server_->listen(QHostAddress::LocalHost, 0)) {
        oauth_server_->deleteLater();
        oauth_server_ = nullptr;
        status_banner_ = "Error has occurred, try again";
        emit statusBannerChanged();
        return;
    }

    const quint16 port = oauth_server_->serverPort();
    const QString redirectUri = QStringLiteral("http://127.0.0.1:%1/callback").arg(port);
    const QString verifier = QUuid::createUuid().toString(QUuid::Id128) + QUuid::createUuid().toString(QUuid::Id128);
    const QByteArray challengeHash = QCryptographicHash::hash(verifier.toUtf8(), QCryptographicHash::Sha256);
    const QString codeChallenge = QString::fromUtf8(challengeHash.toBase64(QByteArray::Base64UrlEncoding | QByteArray::OmitTrailingEquals));
    const QString expectedState = QUuid::createUuid().toString(QUuid::Id128);

    connect(oauth_server_, &QTcpServer::newConnection, this, [this, expectedState, redirectUri, verifier, clientId, isoCountry]() {
        QTcpSocket* socket = oauth_server_->nextPendingConnection();
        if (!socket) return;
        connect(socket, &QTcpSocket::readyRead, this, [this, socket, expectedState, redirectUri, verifier, clientId, isoCountry]() {
            const QByteArray reqBytes = socket->readAll();
            const QByteArray firstLine = reqBytes.split('\n').value(0);
            const QList<QByteArray> parts = firstLine.split(' ');
            QString code;
            QString state;
            if (parts.size() >= 2) {
                const QUrl cbUrl(QStringLiteral("http://127.0.0.1") + QString::fromUtf8(parts[1]));
                const QUrlQuery q(cbUrl);
                code = q.queryItemValue("code");
                state = q.queryItemValue("state");
            }
            socket->write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nConnection: close\r\n\r\n<html><body><h3>Sign-in complete. Return to Telefam.</h3></body></html>");
            socket->disconnectFromHost();
            socket->deleteLater();
            oauth_server_->close();
            oauth_server_->deleteLater();
            oauth_server_ = nullptr;

            if (!code.isEmpty() && state == expectedState) {
                completeGoogleOAuthCode(code, redirectUri, verifier, clientId, isoCountry);
            } else {
                status_banner_ = "Error has occurred, try again";
                emit statusBannerChanged();
            }
        });
    });

    QUrl authUrl(QStringLiteral("https://accounts.google.com/o/oauth2/v2/auth"));
    QUrlQuery query;
    query.addQueryItem("client_id", clientId);
    query.addQueryItem("redirect_uri", redirectUri);
    query.addQueryItem("response_type", "code");
    query.addQueryItem("scope", "openid email profile");
    query.addQueryItem("code_challenge", codeChallenge);
    query.addQueryItem("code_challenge_method", "S256");
    query.addQueryItem("state", expectedState);
    authUrl.setQuery(query);

    if (!QDesktopServices::openUrl(authUrl)) {
        oauth_server_->close();
        oauth_server_->deleteLater();
        oauth_server_ = nullptr;
        status_banner_ = "Error has occurred, try again";
        emit statusBannerChanged();
    }
}

void TelefamDesktopBridge::completeGoogleOAuthCode(
    const QString& authCode,
    const QString& redirectUri,
    const QString& codeVerifier,
    const QString& clientId,
    const QString& isoCountry
) {
    QNetworkRequest req(QUrl(QStringLiteral("https://oauth2.googleapis.com/token")));
    req.setHeader(QNetworkRequest::ContentTypeHeader, "application/x-www-form-urlencoded");
    QUrlQuery params;
    params.addQueryItem("client_id", clientId);
    const QString clientSecret = qEnvironmentVariable("TELEFAM_GOOGLE_CLIENT_SECRET").trimmed();
    if (!clientSecret.isEmpty()) {
        params.addQueryItem("client_secret", clientSecret);
    }
    params.addQueryItem("code", authCode);
    params.addQueryItem("code_verifier", codeVerifier);
    params.addQueryItem("grant_type", "authorization_code");
    params.addQueryItem("redirect_uri", redirectUri);

    QNetworkReply* reply = nam_.post(req, params.toString(QUrl::FullyEncoded).toUtf8());
    connect(reply, &QNetworkReply::finished, this, [this, reply, isoCountry]() {
        reply->deleteLater();
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (reply->error() != QNetworkReply::NoError && isConnectivityError(reply->error())) {
            status_banner_ = "No internet, try again";
            emit statusBannerChanged();
            return;
        }
        if (status >= 200 && status < 300) {
            const QJsonObject obj = QJsonDocument::fromJson(reply->readAll()).object();
            const QString googleIdToken = obj.value("id_token").toString();
            if (!googleIdToken.isEmpty()) {
                signInWithGoogleIdToken(googleIdToken, isoCountry);
                return;
            }
        }
        status_banner_ = "Error has occurred, try again";
        emit statusBannerChanged();
    });
}

void TelefamDesktopBridge::fetchProfile() {
    if (!authenticated_ || access_token_.isEmpty()) return;
    const QNetworkRequest req = buildSignedRequest("GET", "/api/v1/me/profile", QByteArray());
    QNetworkReply* reply = nam_.get(req);
    attachPinningHandlers(reply);
    connect(reply, &QNetworkReply::finished, this, [this, reply]() {
        reply->deleteLater();
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (status >= 200 && status < 300) {
            applyUserJson(QJsonDocument::fromJson(reply->readAll()).object());
        }
    });
}

void TelefamDesktopBridge::saveProfileEdit(
    const QString& displayName,
    const QString& handle,
    const QString& bio,
    const QString& dobIso,
    const QString& gender,
    const QString& countryIso
) {
    QString cleanName = displayName;
    cleanName.remove(QRegularExpression("[<>\\x00-\\x1F\\x7F]"));
    cleanName = cleanName.simplified().left(50);

    QString cleanHandle = handle.trimmed().toLower();
    cleanHandle.remove('@');
    if (cleanName.size() < 2 || !QRegularExpression("^[a-z0-9_]{3,24}$").match(cleanHandle).hasMatch() || !isValidAge13Plus(dobIso)) {
        status_banner_ = "Error has occurred, try again";
        emit statusBannerChanged();
        return;
    }

    QString cleanBio = bio;
    cleanBio.remove(QRegularExpression("[<>\\x00-\\x08\\x0B-\\x1F\\x7F]"));
    cleanBio = cleanBio.trimmed().left(160);

    const QString combined = (cleanName + " " + cleanBio).toLower();
    const bool suspicious = (auth_provider_ == "GOOGLE" && !phone_verified_) &&
        (combined.contains("http://") || combined.contains("https://") || combined.contains("<script") || combined.contains("wa.me/") || combined.contains("t.me/"));
    if (suspicious) {
        requires_phone_verification_ = true;
    }

    display_name_ = cleanName;
    handle_ = cleanHandle;
    bio_ = cleanBio;
    date_of_birth_ = dobIso;
    gender_ = gender;
    country_iso_ = countryIso.toUpper();
    persistProfileSettings();
    emit profileChanged();

    QJsonObject payload{
        {"displayName", cleanName},
        {"handle", cleanHandle},
        {"bio", cleanBio},
        {"dateOfBirth", dobIso},
        {"gender", gender},
        {"countryIso", country_iso_}
    };
    const QByteArray body = QJsonDocument(payload).toJson(QJsonDocument::Compact);

    const QNetworkRequest req = buildSignedRequest("PATCH", "/api/v1/me/profile", body, "application/json", suspicious ? 1 : 0);
    QNetworkReply* reply = nam_.sendCustomRequest(req, "PATCH", body);
    attachPinningHandlers(reply);
    connect(reply, &QNetworkReply::finished, this, [this, reply, body]() {
        reply->deleteLater();
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (reply->error() != QNetworkReply::NoError && isConnectivityError(reply->error())) {
            enqueueOfflineSync("PROFILE_EDIT", QString(), -1, body);
            status_banner_.clear();
            emit statusBannerChanged();
            emit profileSaved();
            return;
        }
        if (status >= 200 && status < 300) {
            applyUserJson(QJsonDocument::fromJson(reply->readAll()).object());
            status_banner_.clear();
            emit statusBannerChanged();
            emit profileSaved();
        } else if (status == 428) {
            requires_phone_verification_ = true;
            persistProfileSettings();
            emit profileChanged();
            enqueueOfflineSync("PROFILE_EDIT", QString(), -1, body);
        } else if (status == 409) {
            status_banner_ = "Username unavailable";
            emit statusBannerChanged();
        } else {
            status_banner_ = "Error has occurred, try again";
            emit statusBannerChanged();
        }
    });
}

void TelefamDesktopBridge::uploadSanitizedMedia(
    const QString& fileUrlOrPath,
    bool isAvatar,
    int slotIndex,
    double cropLeft,
    double cropTop,
    double cropRight,
    double cropBottom
) {
    QString localPath = fileUrlOrPath;
    if (localPath.startsWith("file://")) {
        localPath = QUrl(localPath).toLocalFile();
    }
    QFile src(localPath);
    if (!src.exists() || src.size() <= 0 || src.size() > 15 * 1024 * 1024 || !src.open(QIODevice::ReadOnly)) {
        upload_failed_ = true;
        emit uploadStateChanged();
        return;
    }
    const QByteArray rawBytes = src.read(15 * 1024 * 1024 + 1);
    src.close();
    if (detectSafeImageFormat(rawBytes).isEmpty()) {
        upload_failed_ = true;
        emit uploadStateChanged();
        return;
    }

    QBuffer buf(const_cast<QByteArray*>(&rawBytes));
    buf.open(QIODevice::ReadOnly);
    QImageReader reader(&buf);
    reader.setAutoTransform(true);
    const QImage decoded = reader.read();
    if (decoded.isNull() || decoded.width() < 64 || decoded.height() < 64) {
        upload_failed_ = true;
        emit uploadStateChanged();
        return;
    }

    const int leftPx = qBound(0, static_cast<int>(cropLeft * decoded.width()), decoded.width() - 32);
    const int topPx = qBound(0, static_cast<int>(cropTop * decoded.height()), decoded.height() - 32);
    const int wPx = qBound(32, static_cast<int>((cropRight - cropLeft) * decoded.width()), decoded.width() - leftPx);
    const int hPx = qBound(32, static_cast<int>((cropBottom - cropTop) * decoded.height()), decoded.height() - topPx);

    QImage clean = decoded.copy(leftPx, topPx, wPx, hPx).convertToFormat(QImage::Format_RGB888);
    const int maxDim = isAvatar ? 1024 : 1920;
    if (clean.width() > maxDim || clean.height() > maxDim) {
        clean = clean.scaled(maxDim, maxDim, Qt::KeepAspectRatio, Qt::SmoothTransformation);
    }

    QByteArray sanitizedJpeg;
    QBuffer outBuf(&sanitizedJpeg);
    outBuf.open(QIODevice::WriteOnly);
    if (!clean.save(&outBuf, "JPEG", 85)) {
        upload_failed_ = true;
        emit uploadStateChanged();
        return;
    }

    const QString stagingDir = QStandardPaths::writableLocation(QStandardPaths::AppDataLocation) + "/media_staging";
    QDir().mkpath(stagingDir);
    const QString stagedPath = stagingDir + "/tf_" + QUuid::createUuid().toString(QUuid::Id128) + ".jpg";
    QFile stagedFile(stagedPath);
    if (stagedFile.open(QIODevice::WriteOnly)) {
        stagedFile.write(sanitizedJpeg);
        stagedFile.close();
    }

    if (isAvatar) {
        avatar_url_ = QUrl::fromLocalFile(stagedPath).toString();
    } else if (slotIndex >= 0 && slotIndex < background_urls_.size()) {
        background_urls_[slotIndex] = QUrl::fromLocalFile(stagedPath).toString();
    } else if (background_urls_.size() < 5) {
        background_urls_.append(QUrl::fromLocalFile(stagedPath).toString());
    }
    persistProfileSettings();
    emit profileChanged();

    upload_progress_ = 15;
    upload_failed_ = false;
    emit uploadStateChanged();

    const QString path = isAvatar
        ? QStringLiteral("/api/v1/me/media/avatar")
        : (slotIndex >= 0 ? QStringLiteral("/api/v1/me/media/background?slot=%1").arg(slotIndex)
                          : QStringLiteral("/api/v1/me/media/background"));
    const QNetworkRequest req = buildSignedRequest("POST", path, sanitizedJpeg, "image/jpeg");
    QNetworkReply* reply = nam_.post(req, sanitizedJpeg);
    attachPinningHandlers(reply);
    connect(reply, &QNetworkReply::uploadProgress, this, [this](qint64 sent, qint64 total) {
        if (total > 0) {
            upload_progress_ = qBound(15, static_cast<int>((sent * 95) / total), 95);
            emit uploadStateChanged();
        }
    });
    connect(reply, &QNetworkReply::finished, this, [this, reply, isAvatar, stagedPath, slotIndex]() {
        reply->deleteLater();
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (reply->error() != QNetworkReply::NoError && isConnectivityError(reply->error())) {
            enqueueOfflineSync(isAvatar ? "AVATAR" : "BACKGROUND", stagedPath, slotIndex, QByteArray());
            upload_progress_ = 0;
            upload_failed_ = false;
            emit uploadStateChanged();
            return;
        }
        if (status >= 200 && status < 300) {
            const auto obj = QJsonDocument::fromJson(reply->readAll()).object();
            applyUserJson(obj.value("user").toObject());
            QFile::remove(stagedPath);
            upload_progress_ = 0;
            upload_failed_ = false;
            emit uploadStateChanged();
        } else if (status == 428) {
            requires_phone_verification_ = true;
            persistProfileSettings();
            emit profileChanged();
            enqueueOfflineSync(isAvatar ? "AVATAR" : "BACKGROUND", stagedPath, slotIndex, QByteArray());
        } else {
            upload_progress_ = 0;
            upload_failed_ = true;
            emit uploadStateChanged();
        }
    });
}

void TelefamDesktopBridge::deleteBackgroundSlot(int slotIndex) {
    if (slotIndex < 0 || slotIndex > 4) return;
    if (slotIndex < background_urls_.size()) {
        background_urls_.removeAt(slotIndex);
        persistProfileSettings();
        emit profileChanged();
    }
    const QNetworkRequest req = buildSignedRequest("DELETE", QStringLiteral("/api/v1/me/media/background/%1").arg(slotIndex), QByteArray());
    QNetworkReply* reply = nam_.deleteResource(req);
    attachPinningHandlers(reply);
    connect(reply, &QNetworkReply::finished, this, [this, reply]() {
        reply->deleteLater();
        if (reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt() == 200) {
            applyUserJson(QJsonDocument::fromJson(reply->readAll()).object());
        }
    });
}

void TelefamDesktopBridge::requestPhoneLinkOtp(const QString& isoCountry, const QString& dialCode, const QString& rawNumber) {
    if (!authenticated_ || !phone_valid_) return;
    QJsonObject payload{
        {"countryIso", isoCountry},
        {"dialCode", dialCode},
        {"phoneNumber", rawNumber}
    };
    const QByteArray body = QJsonDocument(payload).toJson(QJsonDocument::Compact);
    const QNetworkRequest req = buildSignedRequest("POST", "/api/v1/auth/firebase/otp/preflight", body);
    QNetworkReply* reply = nam_.post(req, body);
    attachPinningHandlers(reply);
    connect(reply, &QNetworkReply::finished, this, [this, reply]() {
        reply->deleteLater();
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (reply->error() != QNetworkReply::NoError && isConnectivityError(reply->error())) {
            status_banner_ = "No internet, try again";
            emit statusBannerChanged();
            return;
        }
        if (status >= 200 && status < 300) {
            const QJsonObject preflight = QJsonDocument::fromJson(reply->readAll()).object();
            const QString e164 = preflight.value("formattedPhone").toString(formatted_phone_);
            const int cooldown = preflight.value("resendCooldownSeconds").toInt(30);
            sendFirebaseVerificationCode(e164, [this, cooldown](bool ok, const QString& sessionInfo, const QString& errMsg) {
                if (ok) {
                    firebase_challenge_session_ = sessionInfo;
                    status_banner_.clear();
                    emit statusBannerChanged();
                    startCountdown(cooldown);
                    emit phoneLinkOtpRequested();
                } else {
                    status_banner_ = errMsg;
                    emit statusBannerChanged();
                }
            });
        } else {
            status_banner_ = "Error has occurred, try again";
            emit statusBannerChanged();
        }
    });
}

void TelefamDesktopBridge::verifyPhoneLinkOtp(const QString& isoCountry, const QString& dialCode, const QString& rawNumber, const QString& code) {
    Q_UNUSED(dialCode);
    Q_UNUSED(rawNumber);
    if (!authenticated_ || code.length() != 6 || firebase_challenge_session_.isEmpty()) return;

    const QString apiKey = firebaseWebApiKey();
    if (apiKey.isEmpty()) {
        status_banner_ = "Error has occurred, try again";
        emit statusBannerChanged();
        return;
    }

    QJsonObject fbPayload{
        {"sessionInfo", firebase_challenge_session_},
        {"code", code}
    };
    if (!firebase_id_token_.isEmpty()) {
        fbPayload.insert("idToken", firebase_id_token_);
    }

    QNetworkRequest fbReq(QUrl(QStringLiteral("https://identitytoolkit.googleapis.com/v1/accounts:signInWithPhoneNumber?key=") + apiKey));
    fbReq.setHeader(QNetworkRequest::ContentTypeHeader, "application/json");
    QNetworkReply* fbReply = nam_.post(fbReq, QJsonDocument(fbPayload).toJson(QJsonDocument::Compact));
    connect(fbReply, &QNetworkReply::finished, this, [this, fbReply, isoCountry]() {
        fbReply->deleteLater();
        const int fbStatus = fbReply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (fbReply->error() != QNetworkReply::NoError && isConnectivityError(fbReply->error())) {
            status_banner_ = "No internet, try again";
            emit statusBannerChanged();
            return;
        }
        if (fbStatus < 200 || fbStatus >= 300) {
            status_banner_ = "Error has occurred, try again";
            emit statusBannerChanged();
            return;
        }
        const QString freshIdToken = QJsonDocument::fromJson(fbReply->readAll()).object().value("idToken").toString();
        if (freshIdToken.isEmpty()) {
            status_banner_ = "Error has occurred, try again";
            emit statusBannerChanged();
            return;
        }

        const QByteArray body = QJsonDocument(QJsonObject{
            {"firebaseIdToken", freshIdToken},
            {"countryIso", isoCountry}
        }).toJson(QJsonDocument::Compact);
        const QNetworkRequest req = buildSignedRequest("POST", "/api/v1/auth/firebase/link-phone", body);
        QNetworkReply* reply = nam_.post(req, body);
        attachPinningHandlers(reply);
        connect(reply, &QNetworkReply::finished, this, [this, reply, freshIdToken]() {
            reply->deleteLater();
            const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
            if (status >= 200 && status < 300) {
                firebase_id_token_ = freshIdToken;
                firebase_challenge_session_.clear();
                QSettings settings("TelefamCompany", "TelefamDesktop");
                settings.setValue("auth/firebase_id_token", firebase_id_token_);
                applyUserJson(QJsonDocument::fromJson(reply->readAll()).object());
                countdown_timer_.stop();
                status_banner_.clear();
                emit statusBannerChanged();
                emit phoneLinkVerified();
                flushOfflineQueue();
            } else {
                status_banner_ = "Error has occurred, try again";
                emit statusBannerChanged();
            }
        });
    });
}

void TelefamDesktopBridge::enqueueOfflineSync(const QString& kind, const QString& filePath, int slotIndex, const QByteArray& jsonPayload) {
    QSettings settings("TelefamCompany", "TelefamDesktop");
    QStringList queue = settings.value("profile/pending_queue").toStringList();
    QJsonObject obj{
        {"kind", kind},
        {"filePath", filePath},
        {"slotIndex", slotIndex},
        {"payload", QString::fromUtf8(jsonPayload.toBase64())}
    };
    queue.append(QString::fromUtf8(QJsonDocument(obj).toJson(QJsonDocument::Compact)));
    settings.setValue("profile/pending_queue", queue);
    pending_sync_count_ = queue.size();
    emit uploadStateChanged();
}

void TelefamDesktopBridge::retryPendingSync() {
    flushOfflineQueue();
}

void TelefamDesktopBridge::flushOfflineQueue() {
    QSettings settings("TelefamCompany", "TelefamDesktop");
    QStringList queue = settings.value("profile/pending_queue").toStringList();
    if (queue.isEmpty()) return;

    const QString firstRaw = queue.takeFirst();
    settings.setValue("profile/pending_queue", queue);
    pending_sync_count_ = queue.size();
    emit uploadStateChanged();

    const QJsonObject entry = QJsonDocument::fromJson(firstRaw.toUtf8()).object();
    const QString kind = entry.value("kind").toString();
    if (kind == "PROFILE_EDIT") {
        const QByteArray body = QByteArray::fromBase64(entry.value("payload").toString().toUtf8());
        const QNetworkRequest req = buildSignedRequest("PATCH", "/api/v1/me/profile", body);
        QNetworkReply* reply = nam_.sendCustomRequest(req, "PATCH", body);
        attachPinningHandlers(reply);
        connect(reply, &QNetworkReply::finished, this, [this, reply, firstRaw]() {
            reply->deleteLater();
            const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
            if (status >= 200 && status < 300) {
                applyUserJson(QJsonDocument::fromJson(reply->readAll()).object());
                flushOfflineQueue();
            } else {
                QSettings s("TelefamCompany", "TelefamDesktop");
                QStringList q = s.value("profile/pending_queue").toStringList();
                q.prepend(firstRaw);
                s.setValue("profile/pending_queue", q);
                pending_sync_count_ = q.size();
                emit uploadStateChanged();
            }
        });
    } else {
        const QString filePath = entry.value("filePath").toString();
        const int slotIdx = entry.value("slotIndex").toInt(-1);
        QFile f(filePath);
        if (!f.open(QIODevice::ReadOnly)) return;
        const QByteArray bytes = f.readAll();
        f.close();
        const QString path = (kind == "AVATAR")
            ? QStringLiteral("/api/v1/me/media/avatar")
            : (slotIdx >= 0 ? QStringLiteral("/api/v1/me/media/background?slot=%1").arg(slotIdx)
                            : QStringLiteral("/api/v1/me/media/background"));
        const QNetworkRequest req = buildSignedRequest("POST", path, bytes, "image/jpeg");
        QNetworkReply* reply = nam_.post(req, bytes);
        attachPinningHandlers(reply);
        connect(reply, &QNetworkReply::finished, this, [this, reply, filePath, firstRaw]() {
            reply->deleteLater();
            const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
            if (status >= 200 && status < 300) {
                const auto obj = QJsonDocument::fromJson(reply->readAll()).object();
                applyUserJson(obj.value("user").toObject());
                QFile::remove(filePath);
                flushOfflineQueue();
            } else {
                QSettings s("TelefamCompany", "TelefamDesktop");
                QStringList q = s.value("profile/pending_queue").toStringList();
                q.prepend(firstRaw);
                s.setValue("profile/pending_queue", q);
                pending_sync_count_ = q.size();
                emit uploadStateChanged();
            }
        });
    }
}

void TelefamDesktopBridge::loadContacts(bool forceRefresh) {
    if (!authenticated_ || device_blocked_) return;
    fetchContactsPage(0, forceRefresh);
}

void TelefamDesktopBridge::loadMoreContacts() {
    if (!authenticated_ || !contacts_has_more_ || contacts_loading_more_ || contacts_loading_) return;
    fetchContactsPage(contacts_next_page_, false);
}

void TelefamDesktopBridge::setContactsTab(const QString& tab) {
    if (contacts_tab_ == tab && contacts_loaded_once_) return;
    contacts_tab_ = tab;
    contacts_error_.clear();
    emit contactsChanged();
    fetchContactsPage(0, false);
}

void TelefamDesktopBridge::setContactsSearch(const QString& query) {
    const QString clean = query.left(64);
    if (contacts_search_ == clean) return;
    contacts_search_ = clean;
    contacts_error_.clear();
    emit contactsChanged();
    contacts_search_debounce_.start();
}

void TelefamDesktopBridge::applyContactsFilter(const QString& countryIso, const QString& relationship) {
    contacts_country_filter_ = countryIso.trimmed().toUpper();
    contacts_relationship_filter_ = relationship.trimmed().toUpper();
    contacts_error_.clear();
    emit contactsChanged();
    fetchContactsPage(0, false);
}

void TelefamDesktopBridge::setContactsSort(const QString& sort) {
    if (contacts_sort_ == sort) return;
    contacts_sort_ = sort;
    contacts_error_.clear();
    emit contactsChanged();
    fetchContactsPage(0, false);
}

void TelefamDesktopBridge::dismissContactsError() {
    contacts_error_.clear();
    emit contactsChanged();
}

void TelefamDesktopBridge::fetchContactsPage(int page, bool forceRefresh) {
    const bool isDefaultUnfiltered = (page == 0) &&
        contacts_tab_ == "ALL" &&
        contacts_search_.trimmed().isEmpty() &&
        contacts_country_filter_.isEmpty() &&
        contacts_relationship_filter_.isEmpty() &&
        contacts_sort_ == "DEFAULT";

    QSettings settings("TelefamCompany", "TelefamDesktop");
    const qint64 lastSyncedMs = settings.value("contacts/last_synced_ms", 0).toLongLong();
    const qint64 nowMs = QDateTime::currentMSecsSinceEpoch();

    if (!forceRefresh && isDefaultUnfiltered && lastSyncedMs > 0 && (nowMs - lastSyncedMs) < 3600000) {
        const QByteArray rawCached = settings.value("contacts/cached_items_json").toByteArray();
        const QJsonArray cachedArr = QJsonDocument::fromJson(rawCached).array();
        if (!cachedArr.isEmpty()) {
            contacts_list_.clear();
            for (const auto& v : cachedArr) {
                contacts_list_.append(v.toObject().toVariantMap());
            }
            const QByteArray rawCountries = settings.value("contacts/cached_countries_json").toByteArray();
            const QJsonArray cArr = QJsonDocument::fromJson(rawCountries).array();
            contacts_countries_.clear();
            for (const auto& c : cArr) {
                contacts_countries_.append(c.toObject().toVariantMap());
            }
            contacts_has_more_ = false;
            contacts_offline_ = false;
            contacts_loading_ = false;
            contacts_loaded_once_ = true;
            emit contactsChanged();
            flushPendingFollowQueue();
            return;
        }
    }

    if (page == 0) {
        contacts_loading_ = !contacts_loaded_once_ || contacts_list_.isEmpty();
    } else {
        contacts_loading_more_ = true;
    }
    contacts_error_.clear();
    emit contactsChanged();

    flushPendingFollowQueue([this, page, isDefaultUnfiltered]() {
        QUrlQuery query;
        query.addQueryItem("tab", contacts_tab_);
        query.addQueryItem("sort", contacts_sort_);
        query.addQueryItem("page", QString::number(qMax(0, page)));
        query.addQueryItem("pageSize", "25");
        if (!contacts_search_.trimmed().isEmpty()) {
            query.addQueryItem("q", contacts_search_.trimmed());
        }
        if (!contacts_country_filter_.isEmpty()) {
            query.addQueryItem("country", contacts_country_filter_);
        }
        if (!contacts_relationship_filter_.isEmpty()) {
            query.addQueryItem("relationship", contacts_relationship_filter_);
        }

        const QString path = "/api/v1/contacts?" + query.toString(QUrl::FullyEncoded);
        const QNetworkRequest req = buildSignedRequest("GET", path, QByteArray());
        QNetworkReply* reply = nam_.get(req);
        attachPinningHandlers(reply);
        connect(reply, &QNetworkReply::finished, this, [this, reply, page, isDefaultUnfiltered]() {
            reply->deleteLater();
            contacts_loading_ = false;
            contacts_loading_more_ = false;
            contacts_loaded_once_ = true;

            const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
            if (reply->error() != QNetworkReply::NoError && isConnectivityError(reply->error())) {
                if (page == 0) {
                    applyOfflineContactsCache();
                } else {
                    contacts_offline_ = true;
                    contacts_has_more_ = false;
                    emit contactsChanged();
                }
                return;
            }
            if (status == 401) {
                logout();
                return;
            }
            if (status < 200 || status >= 300) {
                contacts_error_ = "Error has occurred, try again";
                emit contactsChanged();
                return;
            }

            const QJsonObject rootObj = QJsonDocument::fromJson(reply->readAll()).object();
            const QJsonArray itemsArr = rootObj.value("items").toArray();
            const QJsonArray countriesArr = rootObj.value("availableCountries").toArray();

            QVariantMap pendingByTarget;
            QSettings settings("TelefamCompany", "TelefamDesktop");
            const QStringList pQueue = settings.value("contacts/pending_follow_queue").toStringList();
            for (const QString& raw : pQueue) {
                const QJsonObject pObj = QJsonDocument::fromJson(raw.toUtf8()).object();
                pendingByTarget.insert(pObj.value("targetUserId").toString(), pObj.value("optimisticRelationship").toString());
            }

            QJsonArray normalizedArr;
            QVariantList newItems;
            for (const auto& v : itemsArr) {
                QJsonObject o = v.toObject();
                const QString id = o.value("id").toString();
                if (pendingByTarget.contains(id)) {
                    o.insert("relationship", pendingByTarget.value(id).toString());
                }
                const QString rawAvatar = o.value("avatarUrl").toString();
                o.insert("avatarUrl", resolveDesktopMediaUrl(rawAvatar));
                normalizedArr.append(o);
                newItems.append(o.toVariantMap());
            }

            if (page == 0) {
                contacts_list_ = newItems;
            } else {
                QSet<QString> seen;
                for (const QVariant& itemVar : contacts_list_) {
                    seen.insert(itemVar.toMap().value("id").toString());
                }
                for (const QVariant& itemVar : newItems) {
                    const QString id = itemVar.toMap().value("id").toString();
                    if (!seen.contains(id)) {
                        contacts_list_.append(itemVar);
                        seen.insert(id);
                    }
                }
            }

            if (!countriesArr.isEmpty()) {
                contacts_countries_.clear();
                for (const auto& c : countriesArr) {
                    contacts_countries_.append(c.toObject().toVariantMap());
                }
            }

            contacts_has_more_ = rootObj.value("hasMore").toBool(false);
            contacts_next_page_ = rootObj.value("nextPage").toInt(page + 1);
            contacts_offline_ = false;
            contacts_error_.clear();

            if (isDefaultUnfiltered) {
                settings.setValue("contacts/cached_items_json", QJsonDocument(normalizedArr).toJson(QJsonDocument::Compact));
                settings.setValue("contacts/cached_countries_json", QJsonDocument(countriesArr).toJson(QJsonDocument::Compact));
                settings.setValue("contacts/last_synced_ms", static_cast<qint64>(rootObj.value("syncedAtEpochMillis").toDouble(static_cast<double>(QDateTime::currentMSecsSinceEpoch()))));
            }
            emit contactsChanged();
        });
    });
}

void TelefamDesktopBridge::applyOfflineContactsCache() {
    QSettings settings("TelefamCompany", "TelefamDesktop");
    const QJsonArray cachedArr = QJsonDocument::fromJson(settings.value("contacts/cached_items_json").toByteArray()).array();
    const QJsonArray countriesArr = QJsonDocument::fromJson(settings.value("contacts/cached_countries_json").toByteArray()).array();

    QString q = contacts_search_.trimmed().toLower();
    if (q.startsWith('@')) q = q.mid(1);

    contacts_list_.clear();
    for (const auto& v : cachedArr) {
        const QVariantMap item = v.toObject().toVariantMap();
        const QString rel = item.value("relationship").toString();
        const QString cIso = item.value("countryIso").toString();
        const QString cName = item.value("countryName").toString();
        const QString name = item.value("displayName").toString();
        const QString handle = item.value("handle").toString();

        bool tabOk = true;
        if (contacts_tab_ == "FOLLOWERS") {
            tabOk = (rel == "FOLLOW_BACK" || rel == "FRIENDS");
        } else if (contacts_tab_ == "FOLLOWING") {
            tabOk = (rel == "FOLLOWING" || rel == "FRIENDS");
        }
        const bool countryOk = contacts_country_filter_.isEmpty() || cIso.compare(contacts_country_filter_, Qt::CaseInsensitive) == 0;
        const bool relOk = contacts_relationship_filter_.isEmpty() || rel == contacts_relationship_filter_;
        const bool qOk = q.isEmpty() ||
            name.toLower().contains(q) ||
            handle.toLower().contains(q) ||
            cIso.toLower().contains(q) ||
            cName.toLower().contains(q);
        if (tabOk && countryOk && relOk && qOk) {
            contacts_list_.append(item);
        }
    }

    contacts_countries_.clear();
    for (const auto& c : countriesArr) {
        contacts_countries_.append(c.toObject().toVariantMap());
    }
    contacts_has_more_ = false;
    contacts_offline_ = true;
    emit contactsChanged();
}

void TelefamDesktopBridge::toggleContactFollow(const QString& targetUserId) {
    if (!authenticated_ || contacts_mutating_ids_.contains(targetUserId)) return;

    int foundIdx = -1;
    QString currentRel = "NONE";
    for (int i = 0; i < contacts_list_.size(); ++i) {
        const QVariantMap m = contacts_list_[i].toMap();
        if (m.value("id").toString() == targetUserId) {
            foundIdx = i;
            currentRel = m.value("relationship").toString();
            break;
        }
    }
    if (foundIdx < 0) return;

    QString actionType = "FOLLOW";
    QString optimisticRel = "FOLLOWING";
    if (currentRel == "FOLLOW_BACK") {
        actionType = "FOLLOW";
        optimisticRel = "FRIENDS";
    } else if (currentRel == "FOLLOWING") {
        actionType = "UNFOLLOW";
        optimisticRel = "NONE";
    } else if (currentRel == "FRIENDS") {
        actionType = "UNFOLLOW";
        optimisticRel = "FOLLOW_BACK";
    }

    contacts_mutating_ids_.insert(targetUserId);
    QVariantMap updated = contacts_list_[foundIdx].toMap();
    updated.insert("relationship", optimisticRel);
    contacts_list_[foundIdx] = updated;
    contacts_error_.clear();
    emit contactsChanged();

    updateCachedContactRelationship(targetUserId, optimisticRel);

    QSettings settings("TelefamCompany", "TelefamDesktop");
    QStringList queue = settings.value("contacts/pending_follow_queue").toStringList();
    QString rollbackBaseline = currentRel;
    QStringList filteredQueue;
    for (const QString& raw : queue) {
        const QJsonObject existing = QJsonDocument::fromJson(raw.toUtf8()).object();
        if (existing.value("targetUserId").toString() == targetUserId) {
            rollbackBaseline = existing.value("previousRelationship").toString(currentRel);
        } else {
            filteredQueue.append(raw);
        }
    }
    QJsonObject entry{
        {"targetUserId", targetUserId},
        {"actionType", actionType},
        {"previousRelationship", rollbackBaseline},
        {"optimisticRelationship", optimisticRel},
        {"createdAt", QDateTime::currentMSecsSinceEpoch()}
    };
    filteredQueue.append(QString::fromUtf8(QJsonDocument(entry).toJson(QJsonDocument::Compact)));
    settings.setValue("contacts/pending_follow_queue", filteredQueue);

    flushPendingFollowQueue([this, targetUserId]() {
        contacts_mutating_ids_.remove(targetUserId);
    });
}

void TelefamDesktopBridge::updateCachedContactRelationship(const QString& targetUserId, const QString& relationship, int mutualCount) {
    QSettings settings("TelefamCompany", "TelefamDesktop");
    QJsonArray cachedArr = QJsonDocument::fromJson(settings.value("contacts/cached_items_json").toByteArray()).array();
    bool changed = false;
    for (int i = 0; i < cachedArr.size(); ++i) {
        QJsonObject obj = cachedArr[i].toObject();
        if (obj.value("id").toString() == targetUserId) {
            obj.insert("relationship", relationship);
            if (mutualCount >= 0) {
                obj.insert("mutualCount", mutualCount);
            }
            cachedArr[i] = obj;
            changed = true;
            break;
        }
    }
    if (changed) {
        settings.setValue("contacts/cached_items_json", QJsonDocument(cachedArr).toJson(QJsonDocument::Compact));
    }
}

void TelefamDesktopBridge::flushPendingFollowQueue(const std::function<void()>& onDone) {
    QSettings settings("TelefamCompany", "TelefamDesktop");
    QStringList queue = settings.value("contacts/pending_follow_queue").toStringList();
    if (queue.isEmpty()) {
        if (onDone) onDone();
        return;
    }

    const QString firstRaw = queue.takeFirst();
    settings.setValue("contacts/pending_follow_queue", queue);

    const QJsonObject entry = QJsonDocument::fromJson(firstRaw.toUtf8()).object();
    const QString targetId = entry.value("targetUserId").toString();
    const QString actionType = entry.value("actionType").toString();
    const QString previousRel = entry.value("previousRelationship").toString("NONE");
    const QString path = "/api/v1/contacts/" + targetId + "/follow";

    const QNetworkRequest req = buildSignedRequest(actionType == "FOLLOW" ? "POST" : "DELETE", path, QByteArray());
    QNetworkReply* reply = (actionType == "FOLLOW") ? nam_.post(req, QByteArray()) : nam_.deleteResource(req);
    attachPinningHandlers(reply);
    connect(reply, &QNetworkReply::finished, this, [this, reply, targetId, previousRel, firstRaw, onDone]() {
        reply->deleteLater();
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (reply->error() != QNetworkReply::NoError && isConnectivityError(reply->error())) {
            QSettings s("TelefamCompany", "TelefamDesktop");
            QStringList q = s.value("contacts/pending_follow_queue").toStringList();
            q.prepend(firstRaw);
            s.setValue("contacts/pending_follow_queue", q);
            contacts_offline_ = true;
            emit contactsChanged();
            if (onDone) onDone();
            return;
        }
        if (status >= 200 && status < 300) {
            const QJsonObject obj = QJsonDocument::fromJson(reply->readAll()).object();
            const QString rel = obj.value("relationship").toString();
            const int mutuals = obj.value("mutualCount").toInt(0);
            updateCachedContactRelationship(targetId, rel, mutuals);
            for (int i = 0; i < contacts_list_.size(); ++i) {
                QVariantMap m = contacts_list_[i].toMap();
                if (m.value("id").toString() == targetId) {
                    m.insert("relationship", rel);
                    m.insert("mutualCount", mutuals);
                    contacts_list_[i] = m;
                    break;
                }
            }
            contacts_offline_ = false;
            emit contactsChanged();
            flushPendingFollowQueue(onDone);
        } else if (status == 429) {
            updateCachedContactRelationship(targetId, previousRel);
            for (int i = 0; i < contacts_list_.size(); ++i) {
                QVariantMap m = contacts_list_[i].toMap();
                if (m.value("id").toString() == targetId) {
                    m.insert("relationship", previousRel);
                    contacts_list_[i] = m;
                    break;
                }
            }
            contacts_error_ = "Error has occurred, try again later";
            emit contactsChanged();
            flushPendingFollowQueue(onDone);
        } else if (status == 401) {
            logout();
            if (onDone) onDone();
        } else {
            updateCachedContactRelationship(targetId, previousRel);
            for (int i = 0; i < contacts_list_.size(); ++i) {
                QVariantMap m = contacts_list_[i].toMap();
                if (m.value("id").toString() == targetId) {
                    m.insert("relationship", previousRel);
                    contacts_list_[i] = m;
                    break;
                }
            }
            emit contactsChanged();
            flushPendingFollowQueue(onDone);
        }
    });
}

void TelefamDesktopBridge::logout() {
    if (!access_token_.isEmpty() && !device_hmac_key_.isEmpty()) {
        const QNetworkRequest req = buildSignedRequest("POST", "/api/v1/auth/logout", QByteArray());
        QNetworkReply* reply = nam_.post(req, QByteArray());
        attachPinningHandlers(reply);
        connect(reply, &QNetworkReply::finished, reply, &QNetworkReply::deleteLater);
    }
    QSettings settings("TelefamCompany", "TelefamDesktop");
    settings.remove("access_token");
    settings.remove("refresh_token");
    settings.remove("auth/firebase_id_token");
    settings.remove("profile/pending_queue");
    settings.remove("contacts/cached_items_json");
    settings.remove("contacts/cached_countries_json");
    settings.remove("contacts/last_synced_ms");
    settings.remove("contacts/pending_follow_queue");
    access_token_.clear();
    refresh_token_.clear();
    firebase_id_token_.clear();
    firebase_verification_session_.clear();
    firebase_challenge_session_.clear();
    authenticated_ = false;
    pending_sync_count_ = 0;
    contacts_list_.clear();
    contacts_countries_.clear();
    contacts_loaded_once_ = false;
    contacts_error_.clear();
    emit contactsChanged();
    emit sessionChanged();
}
