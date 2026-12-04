package com.tanbo.account.util;

import android.app.Activity;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import com.tanbo.account.net.ApiException;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 网络任务辅助类：后台线程执行阻塞的 ApiClient 调用，结果回到主线程，
 * 并自动忽略已经 finish / destroy 的 Activity 回调，避免崩溃与内存泄漏。
 */
public final class Async {

    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Async() {
    }

    /** 后台任务 */
    public interface Task<T> {
        T run() throws Exception;
    }

    /** 回调（主线程） */
    public interface Callback<T> {
        void onSuccess(T data);

        void onError(ApiException e);
    }

    public static <T> void run(Activity owner, Task<T> task, Callback<T> callback) {
        POOL.execute(() -> {
            try {
                final T result = task.run();
                MAIN.post(() -> {
                    if (isAlive(owner)) {
                        callback.onSuccess(result);
                    }
                });
            } catch (ApiException e) {
                MAIN.post(() -> {
                    if (isAlive(owner)) {
                        callback.onError(e);
                    }
                });
            } catch (Exception e) {
                String message = e.getMessage();
                final ApiException wrapped = new ApiException(ApiException.CODE_UNKNOWN,
                        message == null || message.isEmpty() ? "发生未知错误" : "发生未知错误：" + message);
                MAIN.post(() -> {
                    if (isAlive(owner)) {
                        callback.onError(wrapped);
                    }
                });
            }
        });
    }

    private static boolean isAlive(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return false;
        }
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR1 || !activity.isDestroyed();
    }
}
