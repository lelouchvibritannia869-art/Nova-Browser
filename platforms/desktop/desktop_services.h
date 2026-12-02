#pragma once

#include <QHash>
#include <QJsonArray>
#include <QObject>
#include <QString>
#include <QUrl>
#include <QWebEngineProfile>

namespace nova {

enum class ProfileMode { Normal = 0, Private = 1, Guest = 2 };

class NavigationPolicy final {
public:
    static QUrl resolveInput(const QString &raw);
};

class BrowserProfileManager final : public QObject {
public:
    explicit BrowserProfileManager(const QString &dataRoot, QObject *parent = nullptr);
    QWebEngineProfile *profile(ProfileMode mode) const;
    bool isEphemeral(ProfileMode mode) const;
private:
    QHash<int, QWebEngineProfile *> profiles_;
};

class BrowserDataStore final {
public:
    explicit BrowserDataStore(const QString &filePath);
    bool addBookmark(const QUrl &url, const QString &title);
    bool removeBookmark(const QUrl &url);
    void recordVisit(const QUrl &url, const QString &title);
    void clearHistory();
    QJsonArray bookmarks() const;
    QJsonArray history() const;
private:
    static bool isSafeWebUrl(const QUrl &url);
    void load();
    bool save() const;
    QString filePath_;
    QJsonArray bookmarks_;
    QJsonArray history_;
};

} // namespace nova
