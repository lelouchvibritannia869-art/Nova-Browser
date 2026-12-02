#include "desktop_services.h"

#include <QDir>
#include <QFile>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSaveFile>
#include <QUrlQuery>

namespace nova {

QUrl NavigationPolicy::resolveInput(const QString &raw) {
    const QString text = raw.trimmed();
    if (text.isEmpty()) return {};
    const QUrl candidate = QUrl::fromUserInput(text);
    const QString scheme = candidate.scheme().toLower();
    if (candidate.isValid() && !candidate.host().isEmpty() &&
        candidate.userInfo().isEmpty() &&
        (scheme == QStringLiteral("http") || scheme == QStringLiteral("https"))) {
        return candidate;
    }
    if (text.contains(QStringLiteral("://")) || text.contains(QLatin1Char('@')) ||
        text.startsWith(QStringLiteral("file:"), Qt::CaseInsensitive) ||
        text.startsWith(QStringLiteral("javascript:"), Qt::CaseInsensitive) ||
        text.startsWith(QStringLiteral("data:"), Qt::CaseInsensitive)) {
        return {};
    }
    QUrl search(QStringLiteral("https://www.google.com/search"));
    QUrlQuery query;
    query.addQueryItem(QStringLiteral("q"), text);
    search.setQuery(query);
    return search;
}

BrowserProfileManager::BrowserProfileManager(const QString &dataRoot, QObject *parent)
    : QObject(parent) {
    const QString normalPath = QDir(dataRoot).filePath(QStringLiteral("profiles/normal"));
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
}

QWebEngineProfile *BrowserProfileManager::profile(ProfileMode mode) const {
    return profiles_.value(static_cast<int>(mode), nullptr);
}

bool BrowserProfileManager::isEphemeral(ProfileMode mode) const {
    return mode != ProfileMode::Normal;
}

BrowserDataStore::BrowserDataStore(const QString &filePath) : filePath_(filePath) {
    const QFileInfo info(filePath_);
    QDir().mkpath(info.absolutePath());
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

bool BrowserDataStore::isSafeWebUrl(const QUrl &url) {
    const QString scheme = url.scheme().toLower();
    return url.isValid() && !url.host().isEmpty() && url.userInfo().isEmpty() &&
           (scheme == QStringLiteral("http") || scheme == QStringLiteral("https"));
}

bool BrowserDataStore::addBookmark(const QUrl &url, const QString &title) {
    if (!isSafeWebUrl(url)) return false;
    for (const auto &item : bookmarks_) {
        if (item.toObject().value(QStringLiteral("url")).toString() == url.toString()) return true;
    }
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
    for (qsizetype i = bookmarks_.size(); i > 0; --i) {
        if (bookmarks_.at(i - 1).toObject().value(QStringLiteral("url")).toString() == url.toString())
            bookmarks_.removeAt(i - 1);
    }
    return save();
}

void BrowserDataStore::clearHistory() {
    history_ = {};
    save();
}

QJsonArray BrowserDataStore::bookmarks() const { return bookmarks_; }
QJsonArray BrowserDataStore::history() const { return history_; }

} // namespace nova
