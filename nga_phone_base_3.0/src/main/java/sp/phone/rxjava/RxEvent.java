package sp.phone.rxjava;

/**
 * Created by Justwen on 2017/11/25.
 */

public class RxEvent {

    public static final int EVENT_ARTICLE_UPDATE = 0;

    public static final int EVENT_ARTICLE_GO_PAGE = 2;

    public static final int EVENT_ARTICLE_GO_FLOOR = 3;

    /**
     * 站内跳楼：arg 是楼层号（lou，0 是楼主），obj 是 tid。
     * 由帖子页自己算页码、切页并定位，避免为了一楼另开一个单楼的帖子页。
     */
    public static final int EVENT_ARTICLE_LOCATE_POST = 9;

    public static final int EVENT_ARTICLE_TAB_UPDATE = 1;

    public static final int EVENT_INSERT_EMOTICON = 5;

    public static final int EVENT_SHOW_TOPIC_LIST_BY_URL = 7;

    public static final int EVENT_CACHE_TOPIC_CONTENT = 8;

    public int what;

    public int arg;

    public Object obj;

    public RxEvent(int what) {
        this.what = what;
    }

    public RxEvent(int what, int arg) {
        this.what = what;
        this.arg = arg;
    }

    public RxEvent(int what, Object obj) {
        this.what = what;
        this.obj = obj;
    }

    public RxEvent(int what, int arg, Object obj) {
        this.what = what;
        this.arg = arg;
        this.obj = obj;
    }
}
