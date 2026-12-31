using Microsoft.UI.Xaml;
using Xmusic.App.Visuals;
using Xmusic.Core.Models;

namespace Xmusic.App;

public partial class App : Application
{
    private Window? _mainWindow;

    public App()
    {
        InitializeComponent();
        Motion.Apply(InterfaceMotion.Lively);
    }

    protected override void OnLaunched(LaunchActivatedEventArgs args)
    {
        _mainWindow = new MainWindow();
        _mainWindow.Activate();
    }
}
