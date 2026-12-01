package sp.phone.proxy;

import android.content.Context;
import android.os.AsyncTask;
import android.webkit.JavascriptInterface;
import android.widget.Toast;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;

import org.apache.commons.io.IOUtils;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.regex.Pattern;

import gov.anzong.androidnga.R;
import gov.anzong.androidnga.Utils;
import sp.phone.common.PhoneConfiguration;
import sp.phone.param.HttpPostClient;
import sp.phone.util.ActivityUtils;
import gov.anzong.androidnga.common.util.NLog;
import sp.phone.util.StringUtils;

public final class ProxyBridge {

    Context context;
    Toast toast;

    public ProxyBridge(Context ccontext, Toast mtoast) {
        // TODO Auto-generated constructor stub
        context = ccontext;
        toast = mtoast;
    }

    /**
     * 只允许投票页 `vote.js` 生成的那两类 query（投票、结算）。
     *
     * 这个桥挂在开启了 JavaScript 的投票 WebView 上，且请求会带上当前登录态的 cookie。
     * 不设限的话，任何能在这个 WebView 里执行的脚本都能借用户身份请求任意 nuke.php
     * 接口（删帖、改签名、发帖等），即 CWE-79 在桥侧的放大。
     *
     * 双重限制：前缀固定 `__lib=vote&`，其余只允许 query 里合法出现的字符；
     * tid / voteid 都是数字与逗号，再长的合法请求也远小于这里的长度上限。
     */
    private static final Pattern ALLOWED_QUERY =
            Pattern.compile("^__lib=vote&[A-Za-z0-9_=&,.%+\\-]{0,256}$");

    /** 供 [:postURL] 与单元测试共用：入参是否是可以放行的投票 query。 */
    static boolean isAllowedQuery(String url) {
        return url != null && ALLOWED_QUERY.matcher(url).matches();
    }

    @JavascriptInterface
    public void postURL(String url) {
        if (!isAllowedQuery(url)) {
            NLog.e("ProxyBridge", "reject unexpected postURL: " + url);
            return;
        }
        ActivityUtils.getInstance().noticeSaying("正在提交...", context);
        (new AsyncTask<String, Integer, String>() {
            @Override
            protected void onPostExecute(String result) {
                ActivityUtils.getInstance().dismiss();
                if (StringUtils.isEmpty(result))
                    result = "未知错误,请重试";
                if (result.startsWith("操作成功"))
                    result = "操作成功";
                if (toast != null) {
                    toast.setText(result);
                    toast.setDuration(Toast.LENGTH_SHORT);
                    toast.show();
                } else {
                    toast = Toast.makeText(context,
                            result,
                            Toast.LENGTH_SHORT);
                    toast.show();
                }
            }

            @Override
            protected String doInBackground(String... params) {
                if (StringUtils.isEmpty(params[0]))
                    return "选择错误";
                String url = Utils.getNGAHost() + "nuke.php?" + params[0];
                HttpPostClient c = new HttpPostClient(url);
                String cookie = PhoneConfiguration.getInstance().getCookie();
                c.setCookie(cookie);
                try {
                    InputStream input = null;
                    HttpURLConnection conn = c.post_body(params[0]);
                    if (conn != null) {
                        if (conn.getResponseCode() >= 500) {
                            input = null;
                        } else {
                            if (conn.getResponseCode() >= 400) {
                                input = conn.getErrorStream();
                            } else
                                input = conn.getInputStream();
                        }
                    } else {
                        return "网络错误";
                    }

                    if (input != null) {
                        String js = IOUtils.toString(input, "gbk");
                        if (null == js) {
                            return context.getString(R.string.network_error);
                        }
                        js = js.replaceAll("window.script_muti_get_var_store=", "");
                        JSONObject o = null, oerror = null;
                        try {
                            o = (JSONObject) JSON.parseObject(js).get("data");
                            oerror = (JSONObject) JSON.parseObject(js).get("error");
                        } catch (Exception e) {
                            NLog.e("ProxyBridge", "can not parse :\n" + js);
                        }
                        if (o == null) {
                            if (oerror == null) {
                                return "请重新登录";
                            } else {
                                if (!StringUtils.isEmpty(oerror.getString("0"))) {
                                    return oerror.getString("0");
                                } else {
                                    return "二哥又开始乱搞了";
                                }
                            }
                        } else {
                            if (!StringUtils.isEmpty(o.getString("0"))) {
                                return o.getString("0");
                            } else {
                                return "二哥又开始乱搞了";
                            }
                        }
                    } else {
                        return "二哥在用服务器下毛片";
                    }
                } catch (IOException e) {
                }
                return "";
            }
        }).execute(url);
    }

}
