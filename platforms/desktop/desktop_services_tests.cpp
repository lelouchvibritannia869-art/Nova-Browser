#include "desktop_services.h"

#include <QTemporaryDir>
#include <QtTest>

class DesktopServicesTest final : public QObject {
    Q_OBJECT
private slots:
    void resolvesUrlsAndSearchTerms() {
        const auto url = nova::NavigationPolicy::resolveInput(QStringLiteral("https://example.com/path"));
        QCOMPARE(url.scheme(), QStringLiteral("https"));
        QCOMPARE(url.host(), QStringLiteral("example.com"));
        const auto search = nova::NavigationPolicy::resolveInput(QStringLiteral("nova browser test"));
        QCOMPARE(search.host(), QStringLiteral("www.google.com"));
        QCOMPARE(QUrlQuery(search).queryItemValue(QStringLiteral("q")), QStringLiteral("nova browser test"));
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
            store.recordVisit(QUrl(QStringLiteral("https://example.org")), QStringLiteral("Visit"));
            QCOMPARE(store.bookmarks().size(), 1);
            QCOMPARE(store.history().size(), 1);
        }
        nova::BrowserDataStore reopened(path);
        QCOMPARE(reopened.bookmarks().size(), 1);
        QCOMPARE(reopened.history().size(), 1);
        reopened.clearHistory();
        QCOMPARE(reopened.history().size(), 0);
    }
};

QTEST_GUILESS_MAIN(DesktopServicesTest)
#include "desktop_services_tests.moc"
