package gov.anzong.androidnga.activity;

import android.os.Bundle;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;

import gov.anzong.androidnga.R;
import sp.phone.ui.fragment.CacheManagementFragment;

/**
 * 抽屉 - 缓存管理。页面内容见 [CacheManagementFragment]。
 */
public class CacheManagementActivity extends BaseActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setToolbarEnabled(true);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        setupActionBar();
        setupFragment();
    }

    private void setupFragment() {
        FragmentManager fm = getSupportFragmentManager();
        Fragment fragment = fm.findFragmentByTag(CacheManagementFragment.class.getSimpleName());
        if (fragment == null) {
            fragment = new CacheManagementFragment();
            fm.beginTransaction()
                    .replace(R.id.container, fragment, CacheManagementFragment.class.getSimpleName())
                    .commit();
        }
    }
}
