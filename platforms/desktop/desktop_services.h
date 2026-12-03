#pragma once

#include <QHash>
#include <functional>
#include <QList>
#include <QJsonArray>
#include <QObject>
#include <QPointer>
#include <QStringList>
#include <QUrl>
#include <QWebEngineProfile>
#include <QWebEngineUrlRequestInterceptor>

class QLockFile;
class QWebEngineDownloadRequest;
class QWebEngineUrlRequestInfo;

namespace nova {

enum class ProfileMode { Normal = 0, Private = 1, Guest = 2 };

struct BrowserTabRecord {
    QString id;
    QUrl url;
    QString title;
    ProfileMode mode = ProfileMode::Normal;
};

class NavigationPolicy final {
public:
    static QUrl resolveInput(const QString &raw);
};

class BrowserSessionStore final {
public:
    explicit BrowserSessionStore(const QString &filePath);
    bool saveTabs(const QList<BrowserTabRecord> &tabs) const;
    QList<BrowserTabRecord> loadTabs() const;
private:
    QString filePath_;
};

class DomainRequestBlocker final : public QWebEngineUrlRequestInterceptor {
public:
    explicit DomainRequestBlocker(QObject *parent = nullptr);
    void setBlockedDomains(const QStringList &domains);
    QStringList blockedDomains() const;
    static QString normalizeDomain(const QString &domain);
    static bool isBlockedHost(const QString &host, const QStringList &domains);
    void interceptRequest(QWebEngineUrlRequestInfo &info) override;
private:
    QStringList domains_;
};

class DownloadManager final : public QObject {
public:
    using ApprovalHandler = std::function<bool(const QUrl &, const QString &, qint64)>;
    explicit DownloadManager(QWebEngineProfile *profile, const QString &downloadDirectory,
                             const QString &metadataPath = {}, QObject *parent = nullptr);
    QJsonArray downloads() const;
    QStringList activeDownloadIds() const;
    void setApprovalHandler(ApprovalHandler handler);
    bool cancel(const QString &id);
private:
    void handleDownload(QWebEngineDownloadRequest *request);
    void updateDownload(const QString &id, QWebEngineDownloadRequest *request, bool persist);
    void load();
    void save() const;
    QString downloadDirectory_;
    QString metadataPath_;
    ApprovalHandler approvalHandler_;
    QJsonArray records_;
    QHash<QString, QPointer<QWebEngineDownloadRequest>> requests_;
};

class BrowserProfileManager final : public QObject {
public:
    explicit BrowserProfileManager(const QString &dataRoot, QObject *parent = nullptr);
    QWebEngineProfile *profile(ProfileMode mode) const;
    bool isEphemeral(ProfileMode mode) const;
    void setBlockedDomains(const QStringList &domains);
    DownloadManager *downloads(ProfileMode mode) const;
private:
    QHash<int, QWebEngineProfile *> profiles_;
    QHash<int, DomainRequestBlocker *> blockers_;
    QHash<int, DownloadManager *> downloads_;
};

class BrowserDataStore final {
public:
    explicit BrowserDataStore(const QString &filePath);
    bool addBookmark(const QUrl &url, const QString &title);
    bool removeBookmark(const QUrl &url);
    bool recordVisit(const QUrl &url, const QString &title);
    bool clearHistory();
    QJsonArray bookmarks() const;
    QJsonArray history() const;
    QString lastError() const;
private:
    static bool isSafeWebUrl(const QUrl &url);
    bool loadFromDisk();
    bool reloadForWrite(QLockFile &lock);
    bool saveToDisk();
    QString filePath_;
    QJsonArray bookmarks_;
    QJsonArray history_;
    QString lastError_;
};

} // namespace nova
