#include <QAction>
#include <QApplication>
#include <QLineEdit>
#include <QMainWindow>
#include <QProgressBar>
#include <QStatusBar>
#include <QToolBar>
#include <QUrl>
#include <QUrlQuery>
#include <QWebEngineSettings>
#include <QWebEngineView>

static QUrl resolveInput(const QString &raw) {
    const QString text = raw.trimmed();
    if (text.isEmpty()) return {};

    const QUrl candidate = QUrl::fromUserInput(text);
    const QString scheme = candidate.scheme().toLower();
    if (candidate.isValid() && !candidate.host().isEmpty() &&
        (scheme == QStringLiteral("http") || scheme == QStringLiteral("https")) &&
        candidate.userInfo().isEmpty()) {
        return candidate;
    }

    QUrl search(QStringLiteral("https://www.google.com/search"));
    QUrlQuery query;
    query.addQueryItem(QStringLiteral("q"), text);
    search.setQuery(query);
    return search;
}

int main(int argc, char **argv) {
    QApplication app(argc, argv);
    QMainWindow window;
    window.setWindowTitle(QStringLiteral("Nova"));
    window.resize(1280, 820);

    auto *view = new QWebEngineView(&window);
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
    QObject::connect(home, &QAction::triggered, view, [view]() {
        view->load(QUrl(QStringLiteral("https://www.google.com")));
    });
    const auto navigate = [view, address, status]() {
        const QUrl target = resolveInput(address->text());
        if (!target.isValid()) {
            status->showMessage(QStringLiteral("Enter a URL or search term"), 4000);
            return;
        }
        view->load(target);
    };
    QObject::connect(go, &QAction::triggered, &window, navigate);
    QObject::connect(address, &QLineEdit::returnPressed, &window, navigate);
    QObject::connect(view, &QWebEngineView::urlChanged, address,
                     [address](const QUrl &url) { address->setText(url.toString()); });
    QObject::connect(view, &QWebEngineView::titleChanged, &window,
                     [&window](const QString &title) {
        window.setWindowTitle((title.isEmpty() ? QStringLiteral("Nova") :
            title + QStringLiteral(" — Nova")));
    });
    QObject::connect(view, &QWebEngineView::loadStarted, &window, [status, progress]() {
        status->showMessage(QStringLiteral("Loading…"));
        progress->setVisible(true);
    });
    QObject::connect(view, &QWebEngineView::loadProgress, progress, &QProgressBar::setValue);
    QObject::connect(view, &QWebEngineView::loadFinished, &window,
                     [status, progress](bool ok) {
        progress->setVisible(false);
        status->showMessage(ok ? QStringLiteral("Ready") :
            QStringLiteral("Page failed to load"), 5000);
    });

    window.setCentralWidget(view);
    view->load(QUrl(QStringLiteral("https://www.google.com")));
    window.show();
    return app.exec();
}
