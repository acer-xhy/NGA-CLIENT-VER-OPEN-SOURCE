package gov.anzong.androidnga.util;

import android.app.ActivityManager;
import android.content.Context;

import androidx.annotation.NonNull;

import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.annotation.GlideModule;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;
import com.bumptech.glide.load.engine.cache.LruResourceCache;
import com.bumptech.glide.module.AppGlideModule;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.RequestOptions;
import com.bumptech.glide.request.target.Target;

import gov.anzong.androidnga.common.util.CleartextDiagnostics;

/**
 * @author Justwen
 */
@GlideModule
public class CustomGlideModule extends AppGlideModule {

    @Override
    public void applyOptions(Context context, @NonNull GlideBuilder builder) {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            int memoryCacheSize = 1024 * 1024 * am.getMemoryClass() / 3;
            builder.setMemoryCache(new LruResourceCache(memoryCacheSize));
        }
        RequestOptions requestOptions = new RequestOptions();
        requestOptions = requestOptions.format(DecodeFormat.PREFER_ARGB_8888);
        builder.setDefaultRequestOptions(requestOptions);
        int diskLimitMb = GlideCacheConfig.getConfiguredLimitMb(context);
        builder.setDiskCache(new InternalCacheDiskCacheFactory(
                context, GlideCacheConfig.getConfiguredLimitBytes(context)));
        GlideCacheConfig.markAppliedLimitMb(context, diskLimitMb);
        // Glide 走的是 HttpURLConnection，绕开了 OkHttp 那套拦截器，明文被 network_security_config
        // 挡下时只会表现为图片一直空白。挂一个全局默认监听把这类失败落到本地日志里。
        builder.addGlobalRequestListener(new RequestListener<Object>() {
            @Override
            public boolean onLoadFailed(GlideException e, Object model, Target<Object> target,
                                        boolean isFirstResource) {
                // Glide 会把底层的明文 IOException 重新包装成 HttpException，异常里读不到原因，
                // 所以判定主要靠 CleartextDiagnostics 去问系统策略，这里只把原始异常带过去留档。
                CleartextDiagnostics.record(CleartextDiagnostics.SOURCE_IMAGE,
                        model == null ? "" : model.toString(), e);
                return false;
            }

            @Override
            public boolean onResourceReady(Object resource, Object model, Target<Object> target,
                                           DataSource dataSource, boolean isFirstResource) {
                return false;
            }
        });
    }

}
