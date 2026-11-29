#include <QApplication>
#include <QLineEdit>
#include <QMainWindow>
#include <QToolBar>
#include <QAction>
#include <QUrl>
#include <QWebEngineView>

static QUrl resolveInput(const QString &raw) {
    const QString text = raw.trimmed();
    if (text.isEmpty()) return {};
    const QUrl candidate = QUrl::fromUserInput(text);
    if (candidate.isValid() && !candidate.host().isEmpty() &&
        (candidate.scheme() == "http" || candidate.scheme() == "https")) return candidate;
    return QUrl(QStringLiteral("https://www.google.com/search?q=") +
                QString::fromLatin1(QUrl::toPercentEncoding(text)));
}

int main(int argc, char **argv) {
    QApplication app(argc, argv);
    QMainWindow window;
    window.setWindowTitle(QStringLiteral("Nova"));
    window.resize(1280, 820);
    auto *view = new QWebEngineView(&window);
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
    QObject::connect(back, &QAction::triggered, view, &QWebEngineView::back);
    QObject::connect(forward, &QAction::triggered, view, &QWebEngineView::forward);
    QObject::connect(reload, &QAction::triggered, view, &QWebEngineView::reload);
    QObject::connect(home, &QAction::triggered, view, [view]() {
        view->load(QUrl(QStringLiteral("https://www.google.com")));
    });
    QObject::connect(address, &QLineEdit::returnPressed, &window, [view, address]() {
        const QUrl target = resolveInput(address->text());
        if (target.isValid()) view->load(target);
    });
    QObject::connect(view, &QWebEngineView::urlChanged, address,
                     [address](const QUrl &url) { address->setText(url.toString()); });
    QObject::connect(view, &QWebEngineView::titleChanged, &window,
                     [&window](const QString &title) {
        window.setWindowTitle((title.isEmpty() ? QStringLiteral("Nova") :
            title + QStringLiteral(" — Nova")));
    });
    window.setCentralWidget(view);
    view->load(QUrl(QStringLiteral("https://www.google.com")));
    window.show();
    return app.exec();
}
