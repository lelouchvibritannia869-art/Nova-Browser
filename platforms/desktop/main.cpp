#include <QApplication>
#include <QMainWindow>
#include <QLineEdit>
#include <QToolBar>
#include <QWebEngineView>
#include <QUrl>
int main(int argc, char **argv) {
    QApplication app(argc, argv);
    QMainWindow window;
    auto *view = new QWebEngineView(&window);
    auto *bar = window.addToolBar("Navigation");
    auto *address = new QLineEdit(&window);
    address->setPlaceholderText("Search or enter address");
    bar->addWidget(address);
    QObject::connect(address, &QLineEdit::returnPressed, [&] {
        auto text = address->text().trimmed();
        if (!text.contains("://")) text.prepend("https://");
        view->setUrl(QUrl(text));
    });
    window.setCentralWidget(view);
    window.resize(1200, 800);
    window.setWindowTitle("Nova");
    view->setUrl(QUrl("https://www.google.com"));
    window.show();
    return app.exec();
}
