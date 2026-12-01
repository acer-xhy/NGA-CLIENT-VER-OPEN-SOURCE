package gov.anzong.androidnga.base.util;

import com.google.common.base.Strings;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import gov.anzong.androidnga.common.R;
import okhttp3.RequestBody;
import okio.Buffer;

/**
 * @author Justwen
 */
public class StringUtils {

    /**
     * 彩蛋文案。改成首次使用时才读资源。
     *
     * 原先直接写在静态字段初始化里，导致本类**一被加载**就要拿 Context：任何引用本类的
     * JVM 单元测试都会在类初始化阶段失败（`ContextUtils.getContext()` 为 null），
     * 连 `isEmpty` 这种纯字符串判断都用不了。挪成懒加载后行为不变：
     * 首次调用仍读同一份资源，并发首次调用最多重复读一次，结果一致，不必加锁。
     */
    private static String[] sSaying;

    private static String[] sayingArray() {
        if (sSaying == null) {
            sSaying = ContextUtils.getResources().getStringArray(R.array.saying);
        }
        return sSaying;
    }

    private static Map<String, Pattern> sPatternMap = new HashMap<>();

    public static String replaceAll(String content, String regex, String replacement) {
        return getPattern(regex).matcher(content).replaceAll(replacement);
    }

    /**
     * HTML 转义。只处理会破坏标记结构的五个字符，其余原样保留。
     *
     * <p>用在对捕获组内容做属性或文本填充之前：帖子正文是用户可控内容，直接拼进
     * {@code href='...'} 里，一个引号就能闭合属性、引入任意标签或事件处理器。</p>
     */
    public static String escapeHtml(String text) {
        if (text == null) {
            return "";
        }
        if (text.isEmpty()) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&':
                    sb.append("&amp;");
                    break;
                case '<':
                    sb.append("&lt;");
                    break;
                case '>':
                    sb.append("&gt;");
                    break;
                case '"':
                    sb.append("&quot;");
                    break;
                case '\'':
                    sb.append("&#39;");
                    break;
                default:
                    sb.append(c);
                    break;
            }
        }
        return sb.toString();
    }

    /**
     * 同 {@link #replaceAll}，但可以指定哪些捕获组要先做 HTML 转义再填入。
     *
     * <p>只转义真正进入标签属性或标签文本的组，其余组保持"原样代入"的语义——大量既有调用点
     * 依赖这个语义把已经转换好的 HTML 片段再嵌回去，整体转义会把排版打坏。</p>
     */
    public static String replaceAllEscaped(String content, String regex, String replacement,
                                           int... escapedGroups) {
        if (content == null) {
            return null;
        }
        Matcher matcher = getPattern(regex).matcher(content);
        StringBuilder out = new StringBuilder(content.length() + 64);
        int last = 0;
        while (matcher.find()) {
            out.append(content, last, matcher.start());
            out.append(expandReplacement(matcher, replacement, escapedGroups));
            last = matcher.end();
        }
        out.append(content, last, content.length());
        return out.toString();
    }

    private static String expandReplacement(Matcher matcher, String template, int[] escapedGroups) {
        StringBuilder out = new StringBuilder(template.length() + 32);
        int i = 0;
        while (i < template.length()) {
            char c = template.charAt(i);
            boolean isGroupRef = c == '$' && i + 1 < template.length()
                    && Character.isDigit(template.charAt(i + 1));
            if (!isGroupRef) {
                out.append(c);
                i++;
                continue;
            }
            int j = i + 1;
            int group = 0;
            while (j < template.length() && Character.isDigit(template.charAt(j))) {
                group = group * 10 + (template.charAt(j) - '0');
                j++;
            }
            if (group > matcher.groupCount()) {
                // 组号越界时原样保留，不抛异常：一处笔误不该炸掉整篇帖子
                out.append(template, i, j);
            } else {
                String value = matcher.group(group);
                if (value == null) {
                    value = "";
                }
                out.append(isEscapedGroup(escapedGroups, group) ? escapeHtml(value) : value);
            }
            i = j;
        }
        return out.toString();
    }

    private static boolean isEscapedGroup(int[] escapedGroups, int group) {
        if (escapedGroups == null) {
            return false;
        }
        for (int escaped : escapedGroups) {
            if (escaped == group) {
                return true;
            }
        }
        return false;
    }

    public static Pattern getPattern(String regex) {
        Pattern pattern = sPatternMap.get(regex);
        if (pattern == null) {
            pattern = Pattern.compile(regex);
            sPatternMap.put(regex, pattern);
        }
        return pattern;
    }
    public static String requestBody2String(final RequestBody request) {
        try {
            final Buffer buffer = new Buffer();
            if (request != null) {
                request.writeTo(buffer);
                return buffer.readUtf8();
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        return "";
    }
    public static boolean isEmpty(String content) {
        return Strings.isNullOrEmpty(content);
    }


    public static String timeStamp2Date1(String timeStamp) {
        return timeStamp2Date(timeStamp, "yyyy-MM-dd HH:mm:ss");
    }

    public static String timeStamp2Date2(String timeStamp) {
        return timeStamp2Date(timeStamp, "MM-dd HH:mm");
    }

    public static String timeStamp2Date(String timeStamp, String format) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(Long.parseLong(timeStamp) * 1000);
        return new SimpleDateFormat(format, Locale.getDefault()).format(calendar.getTime());
    }

    public static String getSaying() {
        String[] sayings = sayingArray();
        Random random = new Random();
        int num = random.nextInt(sayings.length);
        String str = sayings[num];
        if (str.contains(";")) {
            str = str.replace(";", "-----");
        }
        return str;
    }

}
