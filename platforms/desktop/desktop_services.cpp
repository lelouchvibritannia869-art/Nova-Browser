#include "desktop_services.h"

#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSaveFile>
#include <QRegularExpression>
#include <QUrlQuery>
#include <QUuid>
#include <QWebEngineDownloadRequest>
#include <QWebEngineUrlRequestInfo>

namespace nova {

namespace {
bool isSafeWebUrl(const QUrl &url) {
    const QString scheme = url.scheme().toLower();
    return url.isValid() && !url.host().isEmpty() && url.userInfo().isEmpty() &&
           (scheme == QStringLiteral("http") || scheme == QStringLiteral("https"));
}
}

QUrl NavigationPolicy::resolveInput(const QString &raw) {
    const QString text = raw.trimmed();
    if (text.isEmpty()) return {};
    const QUrl candidate = QUrl::fromUserInput(text);
    const QString scheme = candidate.scheme().toLower();
    if (candidate.isValid() && !candidate.host().isEmpty() && candidate.userInfo().isEmpty() &&
        (scheme == QStringLiteral("http") || scheme == QStringLiteral("https"))) return candidate;
    if (text.contains(QStringLiteral("://")) || text.contains(QLatin1Char('@')) ||
        text.startsWith(QStringLiteral("file:"), Qt::CaseInsensitive) ||
        text.startsWith(QStringLiteral("javascript:"), Qt::CaseInsensitive) ||
        text.startsWith(QStringLiteral("data:"), Qt::CaseInsensitive)) return {};
    QUrl search(QStringLiteral("https://www.google.com/search"));
    QUrlQuery query;
    query.addQueryItem(QStringLiteral("q"), text);
    search.setQuery(query);
    return search;
}

BrowserSessionStore::BrowserSessionStore(const QString &filePath) : filePath_(filePath) {
    QDir().mkpath(QFileInfo(filePath_).absolutePath());
}

bool BrowserSessionStore::saveTabs(const QList<BrowserTabRecord> &tabs) const {
    QJsonArray normalTabs;
    for (const auto &tab : tabs) {
        if (tab.mode != ProfileMode::Normal || tab.id.trimmed().isEmpty() || !isSafeWebUrl(tab.url)) continue;
        QJsonObject item;
        item.insert(QStringLiteral("id"), tab.id);
        item.insert(QStringLiteral("url"), tab.url.toString());
        item.insert(QStringLiteral("title"), tab.title);
        item.insert(QStringLiteral("mode"), static_cast<int>(ProfileMode::Normal));
        normalTabs.append(item);
    }
    QSaveFile file(filePath_);
    if (!file.open(QIODevice::WriteOnly)) return false;
    QJsonObject root;
    root.insert(QStringLiteral("tabs"), normalTabs);
    file.write(QJsonDocument(root).toJson(QJsonDocument::Compact));
    return file.commit();
}

QList<BrowserTabRecord> BrowserSessionStore::loadTabs() const {
    QList<BrowserTabRecord> result;
    QFile file(filePath_);
    if (!file.open(QIODevice::ReadOnly)) return result;
    const auto document = QJsonDocument::fromJson(file.readAll());
    if (!document.isObject()) return result;
    const auto tabs = document.object().value(QStringLiteral("tabs")).toArray();
    for (const auto &value : tabs) {
        const auto item = value.toObject();
        const QUrl url(item.value(QStringLiteral("url")).toString());
        if (item.value(QStringLiteral("mode")).toInt(-1) != static_cast<int>(ProfileMode::Normal) ||
            item.value(QStringLiteral("id")).toString().trimmed().isEmpty() || !isSafeWebUrl(url)) continue;
        result.append({item.value(QStringLiteral("id")).toString(), url,
                       item.value(QStringLiteral("title")).toString(), ProfileMode::Normal});
    }
    return result;
}

DomainRequestBlocker::DomainRequestBlocker(QObject *parent) : QWebEngineUrlRequestInterceptor(parent) {}

QString DomainRequestBlocker::normalizeDomain(const QString &domain) {
    QString value = domain.trimmed().toLower();
    if (value.startsWith(QStringLiteral("*."))) value.remove(0, 2);
    while (value.startsWith(QLatin1Char('.'))) value.remove(0, 1);
    if (value.isEmpty() || value.contains(QLatin1Char('/')) || value.contains(QLatin1Char(':')) ||
        value.contains(QLatin1Char('@')) || value.contains(QRegularExpression(QStringLiteral("\\s")))) return {};
    const QByteArray ascii = QUrl::toAce(value);
    if (ascii.isEmpty()) return {};
    return QString::fromLatin1(ascii).toLower();
}

void DomainRequestBlocker::setBlockedDomains(const QStringList &domains) {
    domains_.clear();
    for (const auto &domain : domains) {
        const QString normalized = normalizeDomain(domain);
        if (!normalized.isEmpty() && !domains_.contains(normalized)) domains_.append(normalized);
    }
}

QStringList DomainRequestBlocker::blockedDomains() const { return domains_; }

bool DomainRequestBlocker::isBlockedHost(const QString &host, const QStringList &domains) {
    const QString normalizedHost = normalizeDomain(host);
    if (normalizedHost.isEmpty()) return false;
    for (const auto &domain : domains) {
        const QString normalizedDomain = normalizeDomain(domain);
        if (!normalizedDomain.isEmpty() &&
            (normalizedHost == normalizedDomain || normalizedHost.endsWith(QLatin1Char('.') + normalizedDomain))) return true;
    }
    return false;
}

void DomainRequestBlocker::interceptRequest(QWebEngineUrlRequestInfo &info) {
    if (isBlockedHost(info.requestUrl().host(), domains_)) info.block(true);
}

DownloadManager::DownloadManager(QWebEngineProfile *profile, const QString &downloadDirectory,
                                 const QString &metadataPath, QObject *parent)
    : QObject(parent), downloadDirectory_(downloadDirectory), metadataPath_(metadataPath) {
    QDir().mkpath(downloadDirectory_);
    if (!metadataPath_.isEmpty()) QDir().mkpath(QFileInfo(metadataPath_).absolutePath());
    load();
    if (profile) connect(profile, &QWebEngineProfile::downloadRequested, this,
                         [this](QWebEngineDownloadRequest *request) { handleDownload(request); });
}

void DownloadManager::load() {
    if (metadataPath_.isEmpty()) return;
    QFile file(metadataPath_);
    if (!file.open(QIODevice::ReadOnly)) return;
    const auto document = QJsonDocument::fromJson(file.readAll());
    if (document.isObject()) records_ = document.object().value(QStringLiteral("downloads")).toArray();
}

void DownloadManager::save() const {
    if (metadataPath_.isEmpty()) return;
    QSaveFile file(metadataPath_);
    if (!file.open(QIODevice::WriteOnly)) return;
    QJsonObject root;
    root.insert(QStringLiteral("downloads"), records_);
    file.write(QJsonDocument(root).toJson(QJsonDocument::Compact));
    file.commit();
}

void DownloadManager::handleDownload(QWebEngineDownloadRequest *request) {
    if (!request) return;
    const QString id = QUuid::createUuid().toString(QUuid::WithoutBraces);
    QString fileName = QFileInfo(request->downloadFileName()).fileName();
    if (fileName.isEmpty() || fileName == QStringLiteral(".") || fileName == QStringLiteral(".."))
        fileName = QStringLiteral("download-") + id;
    request->setDownloadDirectory(downloadDirectory_);
    request->setDownloadFileName(fileName);
    QJsonObject item;
    item.insert(QStringLiteral("id"), id);
    item.insert(QStringLiteral("fileName"), fileName);
    item.insert(QStringLiteral("path"), QDir(downloadDirectory_).filePath(fileName));
    item.insert(QStringLiteral("receivedBytes"), 0);
    item.insert(QStringLiteral("totalBytes"), request->totalBytes());
    item.insert(QStringLiteral("state"), static_cast<int>(request->state()));
    item.insert(QStringLiteral("createdAt"), QDateTime::currentDateTimeUtc().toString(Qt::ISODate));
    records_.append(item);
    requests_.insert(id, request);
    connect(request, &QWebEngineDownloadRequest::receivedBytesChanged, this,
            [this, id, request] { updateDownload(id, request, false); });
    connect(request, &QWebEngineDownloadRequest::totalBytesChanged, this,
            [this, id, request] { updateDownload(id, request, false); });
    connect(request, &QWebEngineDownloadRequest::stateChanged, this,
            [this, id, request] { updateDownload(id, request, true); });
    connect(request, &QObject::destroyed, this, [this, id] { requests_.remove(id); });
    request->accept();
    save();
}

void DownloadManager::updateDownload(const QString &id, QWebEngineDownloadRequest *request, bool persist) {
    if (!request) return;
    for (qsizetype i = 0; i < records_.size(); ++i) {
        auto item = records_.at(i).toObject();
        if (item.value(QStringLiteral("id")).toString() != id) continue;
        item.insert(QStringLiteral("receivedBytes"), request->receivedBytes());
        item.insert(QStringLiteral("totalBytes"), request->totalBytes());
        item.insert(QStringLiteral("state"), static_cast<int>(request->state()));
        records_[i] = item;
        break;
    }
    if (persist) save();
}

QJsonArray DownloadManager::downloads() const { return records_; }

QStringList DownloadManager::activeDownloadIds() const {
    QStringList ids;
    for (auto it = requests_.cbegin(); it != requests_.cend(); ++it)
        if (it.value() && it.value()->state() == QWebEngineDownloadRequest::DownloadInProgress) ids.append(it.key());
    return ids;
}

bool DownloadManager::cancel(const QString &id) {
    const auto request = requests_.value(id);
    if (!request || request->state() != QWebEngineDownloadRequest::DownloadInProgress) return false;
    request->cancel();
    updateDownload(id, request, true);
    return true;
}

BrowserProfileManager::BrowserProfileManager(const QString &dataRoot, QObject *parent) : QObject(parent) {
    const QString normalPath = QDir(dataRoot).filePath(QStringLiteral("profiles/normal"));
    const QString downloadPath = QDir(dataRoot).filePath(QStringLiteral("downloads"));
    QDir().mkpath(normalPath);
    auto *normal = new QWebEngineProfile(QStringLiteral("NovaNormal"), this);
    normal->setPersistentStoragePath(normalPath);
    normal->setCachePath(QDir(normalPath).filePath(QStringLiteral("cache")));
    normal->setPersistentCookiesPolicy(QWebEngineProfile::ForcePersistentCookies);
    normal->setHttpCacheType(QWebEngineProfile::DiskHttpCache);
    normal->setHttpCacheMaximumSize(100 * 1024 * 1024);
    profiles_.insert(static_cast<int>(ProfileMode::Normal), normal);

    auto *privateProfile = new QWebEngineProfile(this);
    privateProfile->setPersistentCookiesPolicy(QWebEngineProfile::NoPersistentCookies);
    privateProfile->setHttpCacheType(QWebEngineProfile::MemoryHttpCache);
    profiles_.insert(static_cast<int>(ProfileMode::Private), privateProfile);

    auto *guestProfile = new QWebEngineProfile(this);
    guestProfile->setPersistentCookiesPolicy(QWebEngineProfile::NoPersistentCookies);
    guestProfile->setHttpCacheType(QWebEngineProfile::MemoryHttpCache);
    profiles_.insert(static_cast<int>(ProfileMode::Guest), guestProfile);

    for (const auto mode : {ProfileMode::Normal, ProfileMode::Private, ProfileMode::Guest}) {
        const int key = static_cast<int>(mode);
        auto *blocker = new DomainRequestBlocker(this);
        profiles_.value(key)->setUrlRequestInterceptor(blocker);
        blockers_.insert(key, blocker);
        const QString metadata = mode == ProfileMode::Normal
            ? QDir(dataRoot).filePath(QStringLiteral("browser/downloads.json")) : QString();
        downloads_.insert(key, new DownloadManager(profiles_.value(key), downloadPath, metadata, this));
    }
}

QWebEngineProfile *BrowserProfileManager::profile(ProfileMode mode) const {
    return profiles_.value(static_cast<int>(mode), nullptr);
}

bool BrowserProfileManager::isEphemeral(ProfileMode mode) const { return mode != ProfileMode::Normal; }

void BrowserProfileManager::setBlockedDomains(const QStringList &domains) {
    for (auto *blocker : blockers_) blocker->setBlockedDomains(domains);
}

DownloadManager *BrowserProfileManager::downloads(ProfileMode mode) const {
    return downloads_.value(static_cast<int>(mode), nullptr);
}

BrowserDataStore::BrowserDataStore(const QString &filePath) : filePath_(filePath) {
    QDir().mkpath(QFileInfo(filePath_).absolutePath());
    load();
}

void BrowserDataStore::load() {
    QFile file(filePath_);
    if (!file.exists() || !file.open(QIODevice::ReadOnly)) return;
    const QJsonDocument doc = QJsonDocument::fromJson(file.readAll());
    if (!doc.isObject()) return;
    bookmarks_ = doc.object().value(QStringLiteral("bookmarks")).toArray();
    history_ = doc.object().value(QStringLiteral("history")).toArray();
}

bool BrowserDataStore::save() const {
    QSaveFile file(filePath_);
    if (!file.open(QIODevice::WriteOnly)) return false;
    QJsonObject root;
    root.insert(QStringLiteral("bookmarks"), bookmarks_);
    root.insert(QStringLiteral("history"), history_);
    file.write(QJsonDocument(root).toJson(QJsonDocument::Compact));
    return file.commit();
}

bool BrowserDataStore::isSafeWebUrl(const QUrl &url) { return nova::isSafeWebUrl(url); }

bool BrowserDataStore::addBookmark(const QUrl &url, const QString &title) {
    if (!isSafeWebUrl(url)) return false;
    for (const auto &item : bookmarks_)
        if (item.toObject().value(QStringLiteral("url")).toString() == url.toString()) return true;
    QJsonObject item;
    item.insert(QStringLiteral("url"), url.toString());
    item.insert(QStringLiteral("title"), title);
    item.insert(QStringLiteral("createdAt"), QDateTime::currentDateTimeUtc().toString(Qt::ISODate));
    bookmarks_.append(item);
    return save();
}

void BrowserDataStore::recordVisit(const QUrl &url, const QString &title) {
    if (!isSafeWebUrl(url)) return;
    QJsonObject item;
    item.insert(QStringLiteral("url"), url.toString());
    item.insert(QStringLiteral("title"), title);
    item.insert(QStringLiteral("visitedAt"), QDateTime::currentDateTimeUtc().toString(Qt::ISODate));
    history_.prepend(item);
    while (history_.size() > 1000) history_.removeLast();
    save();
}

bool BrowserDataStore::removeBookmark(const QUrl &url) {
    for (qsizetype i = bookmarks_.size(); i > 0; --i)
        if (bookmarks_.at(i - 1).toObject().value(QStringLiteral("url")).toString() == url.toString())
            bookmarks_.removeAt(i - 1);
    return save();
}

void BrowserDataStore::clearHistory() { history_ = {}; save(); }
QJsonArray BrowserDataStore::bookmarks() const { return bookmarks_; }
QJsonArray BrowserDataStore::history() const { return history_; }

} // namespace nova
