#include "TelefamDesktopBridge.hpp"
#include "telefam_core.h"

#include <QBuffer>
#include <QCryptographicHash>
#include <QDate>
#include <QDateTime>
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
#include <QUrl>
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
    });
    sync_retry_timer_.start();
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
        const QNetworkRequest req = buildSignedRequest("POST", "/api/v1/auth/otp/send", body);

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
                status_banner_.clear();
                emit statusBannerChanged();
                startCountdown(30);
                emit otpRequested();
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
    if (device_blocked_ || code.length() != 6) return;
    if (telefam_evaluate_tamper_risk() != TELEFAM_RISK_NONE) {
        device_blocked_ = true;
        return;
    }

    bootstrapDeviceKey([this, isoCountry, dialCode, rawNumber, code](bool ready) {
        if (!ready) return;

        QJsonObject payload{
            {"countryIso", isoCountry},
            {"dialCode", dialCode},
            {"phoneNumber", rawNumber},
            {"otpCode", code}
        };
        const QByteArray body = QJsonDocument(payload).toJson(QJsonDocument::Compact);
        const QNetworkRequest req = buildSignedRequest("POST", "/api/v1/auth/otp/verify", body);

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
                const auto doc = QJsonDocument::fromJson(reply->readAll()).object();
                access_token_ = doc.value("accessToken").toString();
                refresh_token_ = doc.value("refreshToken").toString();
                QSettings settings("TelefamCompany", "TelefamDesktop");
                settings.setValue("access_token", access_token_);
                settings.setValue("refresh_token", refresh_token_);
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
    const QNetworkRequest req = buildSignedRequest("POST", "/api/v1/auth/phone/link/send", body);
    QNetworkReply* reply = nam_.post(req, body);
    attachPinningHandlers(reply);
    connect(reply, &QNetworkReply::finished, this, [this, reply]() {
        reply->deleteLater();
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (status >= 200 && status < 300) {
            status_banner_.clear();
            emit statusBannerChanged();
            startCountdown(30);
            emit phoneLinkOtpRequested();
        } else {
            status_banner_ = "Error has occurred, try again";
            emit statusBannerChanged();
        }
    });
}

void TelefamDesktopBridge::verifyPhoneLinkOtp(const QString& isoCountry, const QString& dialCode, const QString& rawNumber, const QString& code) {
    if (!authenticated_ || code.length() != 6) return;
    QJsonObject payload{
        {"countryIso", isoCountry},
        {"dialCode", dialCode},
        {"phoneNumber", rawNumber},
        {"otpCode", code}
    };
    const QByteArray body = QJsonDocument(payload).toJson(QJsonDocument::Compact);
    const QNetworkRequest req = buildSignedRequest("POST", "/api/v1/auth/phone/link/verify", body);
    QNetworkReply* reply = nam_.post(req, body);
    attachPinningHandlers(reply);
    connect(reply, &QNetworkReply::finished, this, [this, reply]() {
        reply->deleteLater();
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (status >= 200 && status < 300) {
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
    settings.remove("profile/pending_queue");
    access_token_.clear();
    refresh_token_.clear();
    authenticated_ = false;
    pending_sync_count_ = 0;
    emit sessionChanged();
}
