#include <QGuiApplication>
#include <QIcon>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include "TelefamDesktopBridge.hpp"

int main(int argc, char* argv[]) {
    QGuiApplication app(argc, argv);
    app.setOrganizationName("TelefamCompany");
    app.setApplicationName("Telefam");
    app.setWindowIcon(QIcon(":/qt/qml/Telefam/Desktop/resources/telefam_icon.png"));

    TelefamDesktopBridge bridge;

    QQmlApplicationEngine engine;
    engine.rootContext()->setContextProperty("telefamBridge", &bridge);
    engine.loadFromModule("Telefam.Desktop", "Main");

    if (engine.rootObjects().isEmpty()) {
        return -1;
    }
    return app.exec();
}
