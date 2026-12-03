#include "desktop_services.h"

#include <QAction>
#include <QApplication>
#include <QDir>
#include <QLineEdit>
#include <QMainWindow>
#include <QMessageBox>
#include <QProgressBar>
#include <QStandardPaths>
#include <QStatusBar>
#include <QToolBar>
#include <QUrl>
#include <QWebEnginePage>
#include <QWebEngineSettings>
#include <QWebEngineView>

int main(int argc, char **argv) {
    QApplication app(argc, argv);
    QCoreApplication::setOrganizationName(QStringLiteral("Nova"));
    QCoreApplication::setApplicationName(QStringLiteral("Nova Browser"));
    const QString dataRoot = QStandardPaths::writableLocation(QStandardPaths::AppDataLocation);

    nova::BrowserProfileManager profiles(dataRoot);
    nova::BrowserDataStore library(QDir(dataRoot).filePath(QStringLiteral("library.json")));

    QMainWindow window;
    if (auto *downloads = profiles.downloads(nova::ProfileMode::Normal)) {
        downloads->setApprovalHandler([&window](const QUrl &url, const QString &fileName, qint64 bytes) {
            QString sizeLabel = QStringLiteral("size unknown");
            if (bytes >= 0 && bytes < 1024LL * 1024 * 1024)
                sizeLabel = QString::number(static_cast<double>(bytes) / (1024.0 * 1024.0), 'f', 1) + QStringLiteral(" MB");
            else if (bytes >= 1024LL * 1024 * 1024)
                sizeLabel = QString::number(static_cast<double>(bytes) / (1024.0 * 1024.0 * 1024.0), 'f', 2) + QStringLiteral(" GB");
            const auto message = QStringLiteral("Download %1 from %2 (%3)?").arg(fileName).arg(url.host()).arg(sizeLabel);
            return QMessageBox::question(&window, QStringLiteral("Confirm download"), message,
                QMessageBox::Yes | QMessageBox::No, QMessageBox::No) == QMessageBox::Yes;
        });
    }
    window.setWindowTitle(QStringLiteral("Nova"));
    window.resize(1280, 820);
    auto *view = new QWebEngineView(&window);
    auto *page = new QWebEnginePage(profiles.profile(nova::ProfileMode::Normal), view);
    view->setPage(page);
    view->settings()->setAttribute(QWebEngineSettings::JavascriptCanOpenWindows, false);

    auto *toolbar = window.addToolBar(QStringLiteral("Navigation"));
    toolbar->setMovable(false);
    auto *back = toolbar->addAction(QStringLiteral("Back"));
    auto *forward = toolbar->addAction(QStringLiteral("Forward"));
    auto *reload = toolbar->addAction(QStringLiteral("Reload"));
    auto *home = toolbar->addAction(QStringLiteral("Home"));
    auto *address = new QLineEdit(&window);
    address->setPlaceholderText(QStringLiteral("Search or enter address"));
    address->setClearButtonEnabled(true);
    toolbar->addWidget(address);
    auto *go = toolbar->addAction(QStringLiteral("Go"));
    auto *progress = new QProgressBar(&window);
    progress->setRange(0, 100);
    progress->setMaximumWidth(120);
    progress->setTextVisible(false);
    progress->setVisible(false);
    toolbar->addWidget(progress);
    auto *status = window.statusBar();

    QObject::connect(back, &QAction::triggered, view, &QWebEngineView::back);
    QObject::connect(forward, &QAction::triggered, view, &QWebEngineView::forward);
    QObject::connect(reload, &QAction::triggered, view, &QWebEngineView::reload);
    QObject::connect(home, &QAction::triggered, view, [view]() { view->load(QUrl(QStringLiteral("https://www.google.com"))); });
    const auto navigate = [view, address, status]() {
        const QUrl target = nova::NavigationPolicy::resolveInput(address->text());
        if (!target.isValid()) { status->showMessage(QStringLiteral("Enter a valid URL or search term"), 4000); return; }
        view->load(target);
    };
    QObject::connect(go, &QAction::triggered, &window, navigate);
    QObject::connect(address, &QLineEdit::returnPressed, &window, navigate);
    QObject::connect(view, &QWebEngineView::urlChanged, address, [address](const QUrl &url) { address->setText(url.toString()); });
    QObject::connect(view, &QWebEngineView::titleChanged, &window, [&window](const QString &title) {
        window.setWindowTitle(title.isEmpty() ? QStringLiteral("Nova") : title + QStringLiteral(" — Nova"));
    });
    QObject::connect(view, &QWebEngineView::loadStarted, &window, [status, progress]() {
        status->showMessage(QStringLiteral("Loading…")); progress->setVisible(true);
    });
    QObject::connect(view, &QWebEngineView::loadProgress, progress, &QProgressBar::setValue);
    QObject::connect(view, &QWebEngineView::loadFinished, &window, [status, progress, view, &library](bool ok) {
        progress->setVisible(false);
        status->showMessage(ok ? QStringLiteral("Ready") : QStringLiteral("Page failed to load"), 5000);
        if (ok && !library.recordVisit(view->url(), view->title()))
            status->showMessage(QStringLiteral("History could not be saved: %1").arg(library.lastError()), 5000);
    });

    window.setCentralWidget(view);
    view->load(QUrl(QStringLiteral("https://www.google.com")));
    window.show();
    return app.exec();
}
