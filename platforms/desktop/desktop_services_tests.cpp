#include "desktop_services.h"

#include <QTemporaryDir>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QLockFile>
#include <QtTest>
#include <QUrlQuery>

class DesktopServicesTest final : public QObject {
    Q_OBJECT
private slots:
    void resolvesUrlsAndSearchTerms() {
        const auto url = nova::NavigationPolicy::resolveInput(QStringLiteral("https://example.com/path"));
        QCOMPARE(url.scheme(), QStringLiteral("https"));
        QCOMPARE(url.host(), QStringLiteral("example.com"));
        const auto atSearch = nova::NavigationPolicy::resolveInput(QStringLiteral("meaning of @ symbol"));
        QCOMPARE(atSearch.host(), QStringLiteral("www.google.com"));
        QCOMPARE(QUrlQuery(atSearch).queryItemValue(QStringLiteral("q"), QUrl::FullyDecoded), QStringLiteral("meaning of @ symbol"));
        const auto plusSearch = nova::NavigationPolicy::resolveInput(QStringLiteral("C++ tutorial"));
        QVERIFY(plusSearch.query(QUrl::FullyEncoded).contains(QStringLiteral("q=C%2B%2B%20tutorial")));
        QCOMPARE(QUrlQuery(plusSearch).queryItemValue(QStringLiteral("q"), QUrl::FullyDecoded), QStringLiteral("C++ tutorial"));
        const auto credentialUrl = nova::NavigationPolicy::resolveInput(QStringLiteral("https://user:pass@example.com"));
        QVERIFY(!credentialUrl.isValid());
        const auto search = nova::NavigationPolicy::resolveInput(QStringLiteral("nova browser test"));
        QCOMPARE(search.host(), QStringLiteral("www.google.com"));
        QCOMPARE(QUrlQuery(search).queryItemValue(QStringLiteral("q")), QStringLiteral("nova browser test"));
        const auto literalPercent = nova::NavigationPolicy::resolveInput(QStringLiteral("nova browser %41"));
        QCOMPARE(QUrlQuery(literalPercent).queryItemValue(QStringLiteral("q"), QUrl::FullyDecoded), QStringLiteral("nova browser %41"));
    }
    void rejectsUnsafeNavigationInputs() {
        QVERIFY(!nova::NavigationPolicy::resolveInput(QStringLiteral("https://user:pass@example.com")).isValid());
        QVERIFY(!nova::NavigationPolicy::resolveInput(QStringLiteral("javascript:alert(1)")).isValid());
        QVERIFY(!nova::NavigationPolicy::resolveInput(QStringLiteral("file:///etc/passwd")).isValid());
    }
    void persistsOnlySafeBookmarksAndHistory() {
        QTemporaryDir dir;
        QVERIFY(dir.isValid());
        const QString path = dir.filePath(QStringLiteral("browser/library.json"));
        {
            nova::BrowserDataStore store(path);
            QVERIFY(store.addBookmark(QUrl(QStringLiteral("https://example.com")), QStringLiteral("Example")));
            QVERIFY(!store.addBookmark(QUrl(QStringLiteral("file:///secret")), QStringLiteral("Unsafe")));
            QVERIFY(store.recordVisit(QUrl(QStringLiteral("https://example.org")), QStringLiteral("Visit")));
            QCOMPARE(store.bookmarks().size(), 1);
            QCOMPARE(store.history().size(), 1);
        }
        nova::BrowserDataStore reopened(path);
        QCOMPARE(reopened.bookmarks().size(), 1);
        QCOMPARE(reopened.history().size(), 1);
        QVERIFY(reopened.clearHistory());
        QCOMPARE(reopened.history().size(), 0);
    }
    void persistsNormalTabsOnly() {
        QTemporaryDir dir;
        QVERIFY(dir.isValid());
        nova::BrowserSessionStore store(dir.filePath(QStringLiteral("browser/session.json")));
        const QList<nova::BrowserTabRecord> tabs = {
            {QStringLiteral("normal-1"), QUrl(QStringLiteral("https://example.com")), QStringLiteral("Normal"), nova::ProfileMode::Normal},
            {QStringLiteral("private-1"), QUrl(QStringLiteral("https://private.example")), QStringLiteral("Private"), nova::ProfileMode::Private},
            {QStringLiteral("guest-1"), QUrl(QStringLiteral("https://guest.example")), QStringLiteral("Guest"), nova::ProfileMode::Guest},
            {QStringLiteral("unsafe"), QUrl(QStringLiteral("file:///secret")), QStringLiteral("Unsafe"), nova::ProfileMode::Normal}
        };
        QVERIFY(store.saveTabs(tabs));
        const auto restored = store.loadTabs();
        QCOMPARE(restored.size(), 1);
        QCOMPARE(restored.first().id, QStringLiteral("normal-1"));
        QVERIFY(restored.first().mode == nova::ProfileMode::Normal);
        QList<nova::BrowserTabRecord> tooManyTabs;
        for (int i = 0; i < 105; ++i) {
            tooManyTabs.append({QStringLiteral("normal-%1").arg(i), QUrl(QStringLiteral("https://example.com/%1").arg(i)), QStringLiteral("Normal"), nova::ProfileMode::Normal});
        }
        QVERIFY(store.saveTabs(tooManyTabs));
        QCOMPARE(store.loadTabs().size(), 100);
    }
    void normalizesAndMatchesBlockedDomains() {
        nova::DomainRequestBlocker blocker;
        blocker.setBlockedDomains({QStringLiteral(" *.Example.COM "), QStringLiteral("tracker.test/path"), QStringLiteral("example.com")});
        QCOMPARE(blocker.blockedDomains().size(), 1);
        QVERIFY(nova::DomainRequestBlocker::isBlockedHost(QStringLiteral("example.com"), blocker.blockedDomains()));
        QVERIFY(nova::DomainRequestBlocker::isBlockedHost(QStringLiteral("ads.example.com"), blocker.blockedDomains()));
        QVERIFY(!nova::DomainRequestBlocker::isBlockedHost(QStringLiteral("notexample.com"), blocker.blockedDomains()));
        QVERIFY(!nova::DomainRequestBlocker::isBlockedHost(QStringLiteral("safe.test"), blocker.blockedDomains()));
    }
    void unreadableLibraryIsNotOverwritten() {
        QTemporaryDir dir;
        QVERIFY(dir.isValid());
        const QString path = dir.filePath(QStringLiteral("browser/library.json"));
        QVERIFY(QDir().mkpath(QFileInfo(path).absolutePath()));
        QFile file(path);
        QVERIFY(file.open(QIODevice::WriteOnly));
        const QByteArray broken = QByteArrayLiteral("{broken");
        QCOMPARE(file.write(broken), qint64(broken.size()));
        file.close();
        nova::BrowserDataStore store(path);
        QVERIFY(!store.recordVisit(QUrl(QStringLiteral("https://example.com")), QStringLiteral("Visit")));
        QVERIFY(!store.lastError().isEmpty());
        QVERIFY(file.open(QIODevice::ReadOnly));
        QCOMPARE(file.readAll(), broken);
    }
    void failedBookmarkCanBeRetriedAfterStorageRecovers() {
        QTemporaryDir dir;
        QVERIFY(dir.isValid());
        const QString path = dir.filePath(QStringLiteral("browser/library.json"));
        QVERIFY(QDir().mkpath(path)); // Existing directory makes the library path unreadable as a file.
        nova::BrowserDataStore store(path);
        const QUrl url(QStringLiteral("https://example.com"));
        QVERIFY(!store.addBookmark(url, QStringLiteral("Example")));
        QVERIFY(!store.lastError().isEmpty());
        QVERIFY(QDir(path).removeRecursively());
        QVERIFY(store.addBookmark(url, QStringLiteral("Example")));
        QCOMPARE(store.bookmarks().size(), 1);
    }
    void separateStoresReloadBeforeWriting() {
        QTemporaryDir dir;
        QVERIFY(dir.isValid());
        const QString path = dir.filePath(QStringLiteral("browser/library.json"));
        nova::BrowserDataStore first(path);
        nova::BrowserDataStore second(path);
        QVERIFY(first.addBookmark(QUrl(QStringLiteral("https://one.example")), QStringLiteral("One")));
        QVERIFY(second.addBookmark(QUrl(QStringLiteral("https://two.example")), QStringLiteral("Two")));
        nova::BrowserDataStore reopened(path);
        QCOMPARE(reopened.bookmarks().size(), 2);
    }
    void clearHistoryReportsLockFailureAndCanRetry() {
        QTemporaryDir dir;
        QVERIFY(dir.isValid());
        const QString path = dir.filePath(QStringLiteral("browser/library.json"));
        nova::BrowserDataStore store(path);
        QVERIFY(store.recordVisit(QUrl(QStringLiteral("https://example.org")), QStringLiteral("Visit")));
        QLockFile otherWriter(path + QStringLiteral(".lock"));
        QVERIFY(otherWriter.tryLock());
        QVERIFY(!store.clearHistory());
        QCOMPARE(store.history().size(), 1);
        otherWriter.unlock();
        QVERIFY(store.clearHistory());
        QCOMPARE(store.history().size(), 0);
    }
};

QTEST_GUILESS_MAIN(DesktopServicesTest)
#include "desktop_services_tests.moc"
