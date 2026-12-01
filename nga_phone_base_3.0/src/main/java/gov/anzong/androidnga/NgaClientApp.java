package gov.anzong.androidnga;

import android.app.Activity;
import android.app.Application;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.os.Process;
import android.webkit.WebView;

import com.justwen.androidnga.base.network.retrofit.RetrofitHelper;
import com.justwen.androidnga.base.router.LoginGuard;
import com.justwent.androidnga.bu.UserManager;

import org.apache.commons.io.FileUtils;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import gov.anzong.androidnga.activity.compose.board.ForumBoardViewModel;
import gov.anzong.androidnga.arouter.ARouterConstants;
import gov.anzong.androidnga.base.logger.Logger;
import gov.anzong.androidnga.base.util.ContextUtils;
import gov.anzong.androidnga.base.util.PreferenceUtils;
import gov.anzong.androidnga.base.util.ThreadUtils;
import gov.anzong.androidnga.common.PreferenceKey;
import gov.anzong.androidnga.common.util.NLog;
import gov.anzong.androidnga.common.util.ReflectUtils;
import gov.anzong.androidnga.db.AppDatabase;
import gov.anzong.androidnga.db.cache.CacheDatabase;
import gov.anzong.androidnga.db.cache.CacheStorageRepository;
import gov.anzong.androidnga.router.NgaRouteTable;
import gov.anzong.androidnga.account.AccountDataScope;
import sp.phone.common.UserManagerImpl;
import sp.phone.common.VersionUpgradeHelper;
import sp.phone.task.CheckInTask;
import sp.phone.theme.ThemeManager;

public class NgaClientApp extends Application {

    private static final String TAG = NgaClientApp.class.getSimpleName();

    private static boolean sNewVersion;

    private static NgaClientApp sInstance;

    /**
     * 当前进程内存活的 Activity，切换竖屏开关后需要立刻对它们生效。
     */
    private final List<Activity> mActivities = new ArrayList<>();

    @Override
    public void onCreate() {
        sInstance = this;
        registerOrientationCallbacks();
        ContextUtils.setApplication(this);
        initLogger();
        PreferenceUtils.transfer(this);
        // 夜间策略要早于任何 Activity 创建写给系统（setApplicationNightMode 会持久到系统侧），
        // 系统绘制启动画面时才知道应用用的是哪套主题，否则会按系统 uiMode 先画一帧错色。
        ThemeManager.getInstance();
        // 冻结老版本本地数据的归属账号，必须早于任何切号动作
        AccountDataScope.INSTANCE.init();
        checkNewVersion();
        VersionUpgradeHelper.upgrade();
        AppDatabase.init(this);
        CacheDatabase.init(this);
        ThreadUtils.postOnSubThread(() ->
                CacheStorageRepository.INSTANCE.clearLegacyCoilCache(this));
        initCoreModule();
        initRouter();
        // 签到只依赖已经初始化好的账号快照与网络栈，跟首屏无关。排到主线程队列末尾，
        // 让 Activity 创建和首帧先跑；功能不变，仍然每次进程启动都会执行。
        ThreadUtils.postOnMainThread(this::checkIn);
        super.onCreate();

        // fixWebViewMultiProcessException();
        Thread.setDefaultUncaughtExceptionHandler(new ExceptionHandlerProxy(Thread.getDefaultUncaughtExceptionHandler()));
    }

    private void initLogger() {
        Logger.setBuildDebugMode(BuildConfig.DEBUG);
        Logger.d(TAG, "app nga android start");
        NLog.setDebug(BuildConfig.DEBUG);
    }

    /**
     * 屏幕方向由设置项「强制竖屏」决定：开启时锁定竖屏，关闭时跟随系统旋转。
     * 运行时逐个 Activity 设置方向，可覆盖清单里声明的 screenOrientation，
     * 也能兜住后续新增的、或被三方清单合并进来的 Activity。
     */
    private void registerOrientationCallbacks() {
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                mActivities.add(activity);
                applyOrientation(activity);
            }

            @Override
            public void onActivityStarted(Activity activity) {
            }

            @Override
            public void onActivityResumed(Activity activity) {
            }

            @Override
            public void onActivityPaused(Activity activity) {
            }

            @Override
            public void onActivityStopped(Activity activity) {
            }

            @Override
            public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
            }

            @Override
            public void onActivityDestroyed(Activity activity) {
                mActivities.remove(activity);
            }
        });
    }

    private void applyOrientation(Activity activity) {
        if (activity == null) {
            return;
        }
        boolean forcePortrait = PreferenceUtils.getData(PreferenceKey.KEY_FORCE_PORTRAIT, true);
        int target = forcePortrait
                ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR;
        if (activity.getRequestedOrientation() != target) {
            activity.setRequestedOrientation(target);
        }
    }

    /**
     * 设置页切换「强制竖屏」后调用，让已经在前台的页面立即跟随新设置。
     */
    public static void applyOrientationSetting() {
        NgaClientApp app = sInstance;
        if (app == null) {
            return;
        }
        for (Activity activity : new ArrayList<>(app.mActivities)) {
            app.applyOrientation(activity);
        }
    }

    private void fixWebViewMultiProcessException() {
        try {
            File dataDir = getDataDir();
            File[] dirs = dataDir.listFiles();

            Object ppidObj = ReflectUtils.invokeMethod(Process.class, "myPpid");

            int ppid = ppidObj != null ? (int) ppidObj : Process.myPid();

            if (dirs != null) {
                for (File dir : dirs) {
                    if (dir.getName().contains("webview")) {
                        if (!dir.getName().contains("webview_" + ppid)) {
                            ThreadUtils.postOnSubThread(() -> {
                                try {
                                    FileUtils.deleteDirectory(dir);
                                } catch (IOException e) {
                                    e.printStackTrace();
                                }
                            });

                        }
                    }
                }
            }

            WebView.setDataDirectorySuffix(String.valueOf(ppid));
        } catch (Throwable throwable) {
            throwable.printStackTrace();
        }

    }

    private void initRouter() {
        // 路由表 / 服务表一次性注册，取代原 ARouter 的注解扫描
        NgaRouteTable.install(this, BuildConfig.DEBUG);
        // 需要登录的页面统一在目标 Activity 里用 LoginGuard 拦截（替代原 ARouter 拦截器）
        LoginGuard.INSTANCE.setLoginChecker(() -> UserManagerImpl.getInstance().hasValidUser());
        LoginGuard.INSTANCE.addGatedPaths(ARouterConstants.ACTIVITY_NEED_LOGIN);
    }

    private void initCoreModule() {
        UserManagerImpl.getInstance().initialize(this);
        UserManager.INSTANCE.getActiveUser();
        // 账号已由 SP 快照在 UserManager 初始化时同步还原，启动早期就能取到 cookie，
        // 这里不再需要任何定长等待。读库仍是后台任务，依赖登录态的请求统一在 provider 里等它完成；
        // 这个 lambda 只在 OkHttp 的网络线程执行，不会阻塞主线程。
        RetrofitHelper.setCookieProvider(() -> {
            UserManager.INSTANCE.awaitReady();
            return UserManagerImpl.getInstance().getCookie();
        });
//        // 注册crashHandler
//        CrashHandler.getInstance().init(this);
        initCoreModuleAsync();

    }

    private void initCoreModuleAsync() {
        ThreadUtils.postOnSubThread(new Runnable() {
            @Override
            public void run() {
                ForumBoardViewModel.INSTANCE.getBoardLiveData();
            }
        });
    }

    private void checkNewVersion() {
        int versionCode = PreferenceUtils.getData(PreferenceKey.VERSION_CODE, 0);
        if (BuildConfig.VERSION_CODE > versionCode) {
            PreferenceUtils.putData(PreferenceKey.PREVIOUS_VERSION_CODE, versionCode);
            PreferenceUtils.putData(PreferenceKey.VERSION_CODE, BuildConfig.VERSION_CODE);
            sNewVersion = true;
            PreferenceUtils.putData(PreferenceKey.KEY_WEBVIEW_DATA_INDEX, 0);
        }
    }

    private void checkIn() {
        CheckInTask.autoCheckIn(this);
    }

    public static boolean isNewVersion() {
        return sNewVersion;
    }

    public static void setNewVersion(boolean newVersion) {
        sNewVersion = newVersion;
    }

}
