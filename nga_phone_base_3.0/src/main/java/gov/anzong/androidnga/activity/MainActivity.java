package gov.anzong.androidnga.activity;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;

import gov.anzong.androidnga.NgaClientApp;
import gov.anzong.androidnga.R;
import gov.anzong.androidnga.activity.compose.drawer.NavigationDrawerFragment;
import gov.anzong.androidnga.base.util.PermissionUtils;
import gov.anzong.androidnga.base.util.ThemeUtils;
import sp.phone.common.UpdateChecker;
import sp.phone.common.UpdateDownloader;
import sp.phone.theme.ThemeManager;
import sp.phone.ui.fragment.dialog.VersionUpgradeDialogFragment;
import sp.phone.util.ActivityUtils;

public class MainActivity extends BaseActivity {

    private boolean mIsNightMode;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setToolbarEnabled(true);
        setComposeEnabled(true);
        EdgeToEdge.enable((ComponentActivity) this);
        super.onCreate(savedInstanceState);
        ThemeUtils.init(this);
        checkPermission();
        checkNewVersion();
        // 延迟检查更新：24 小时内只查一次，避开首屏
        new Handler(Looper.getMainLooper()).postDelayed(() -> UpdateChecker.checkIfDue(this), 8000);
        initView();
        mIsNightMode = ThemeManager.getInstance().isNightMode();
        setTitle(R.string.start_title);
        fixMultiMainActivityIssue();
    }

    private void fixMultiMainActivityIssue() {
        if (!isTaskRoot()) {
            finish();
        }
    }

    private void checkPermission() {
        // targetSdk 30 起 WRITE_EXTERNAL_STORAGE 已不可授予，启动时再请求只会立刻收到一次拒绝回调，
        // 既拿不到权限，又要多走一次启动 IPC。低版本仍保留原逻辑。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return;
        }
        try {
            PermissionUtils.request(this, null, Manifest.permission.WRITE_EXTERNAL_STORAGE);
        } catch (Exception e) {
            // ignore
        }

    }

    private void checkNewVersion() {
        Application app = getApplication();
        if (app instanceof NgaClientApp) {
            if (NgaClientApp.isNewVersion()) {
                new VersionUpgradeDialogFragment().show(getSupportFragmentManager(), null);
            }
        }
    }

    @Override
    protected void onResume() {
        if (mIsNightMode != ThemeManager.getInstance().isNightMode()) {
            finish();
            startActivity(getIntent());
        }
        super.onResume();
        // 从「安装未知应用」设置页返回后自动继续安装
        UpdateDownloader.tryResumePendingInstall(this);
    }

    private void initView() {
        FragmentManager fm = getSupportFragmentManager();
        Fragment fragment = fm.findFragmentByTag(NavigationDrawerFragment.class.getSimpleName());
        if (fragment == null) {
            // 用 commitNow 而不是 commit：commit 只是把事务排进主线程队列，首帧可能先把空容器画出来，
            // 下一帧才填上内容，冷启动看着会闪一下。commitNow 在 onCreate 里同步执行完，
            // 首帧就是带内容的画面。此处没有 addToBackStack，也不在事务执行过程中，符合 commitNow 的使用前提。
            fm.beginTransaction()
                    .replace(android.R.id.content, new NavigationDrawerFragment(), NavigationDrawerFragment.class.getSimpleName())
                    .commitNow();
        }

    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == ActivityUtils.REQUEST_CODE_SETTING && resultCode == Activity.RESULT_OK) {
            recreate();
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

}
