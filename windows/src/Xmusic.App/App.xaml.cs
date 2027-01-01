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
        UnhandledException += (_, args) =>
        {
            if (args.Exception is not null)
            {
                Program.LogCrash("Application.UnhandledException", args.Exception);
            }
        };
        Motion.Apply(InterfaceMotion.Lively);
    }

    protected override void OnLaunched(LaunchActivatedEventArgs args)
    {
        try
        {
            _mainWindow = new MainWindow();
            _mainWindow.Activate();
        }
        catch (Exception ex)
        {
            Program.LogCrash("App.OnLaunched", ex);
            throw;
        }
    }
}
