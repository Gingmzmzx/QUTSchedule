package com.netessx.qutschedule;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.netessx.qutschedule.data.ScheduleStore;
import com.netessx.qutschedule.live.LiveUpdateService;
import com.netessx.qutschedule.model.Course;
import com.netessx.qutschedule.model.Todo;
import com.netessx.qutschedule.reminder.ReminderScheduler;
import com.netessx.qutschedule.reminder.TodoReminderScheduler;
import com.netessx.qutschedule.ui.AgendaFragment;
import com.netessx.qutschedule.ui.CourseEditActivity;
import com.netessx.qutschedule.ui.ImportActivity;
import com.netessx.qutschedule.ui.MineFragment;
import com.netessx.qutschedule.ui.SettingsActivity;
import com.netessx.qutschedule.ui.TodayFragment;
import com.netessx.qutschedule.ui.TodoEditActivity;
import com.netessx.qutschedule.ui.WeekFragment;
import com.netessx.qutschedule.widget.ScheduleWidgetProvider;

/** 宿主：承载今日 / 课表 / 日程 / 我的四个页面，并统一处理编辑、删除与提醒同步。 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG_TODAY = "today";
    private static final String TAG_SCHEDULE = "schedule";
    private static final String TAG_AGENDA = "agenda";
    private static final String TAG_MINE = "mine";
    /** 重建后恢复选中的页签。 */
    private static final String KEY_TAB = "tab";

    private TodayFragment todayFragment;
    private WeekFragment weekFragment;
    private AgendaFragment agendaFragment;
    private MineFragment mineFragment;
    private String currentTag = TAG_TODAY;

    private final ActivityResultLauncher<Intent> pageLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> refreshAll());

    private final ActivityResultLauncher<String> notificationLauncher = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (!granted) {
                    Toast.makeText(this, R.string.settings_notification_permission,
                            Toast.LENGTH_LONG).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 上次闪退过就先看崩溃界面：崩溃当场弹窗常被系统拦掉，这里是唯一能保证看到日志的地方
        if (com.netessx.qutschedule.util.CrashLog.hasPending(this)) {
            startActivity(new Intent(this, com.netessx.qutschedule.ui.CrashActivity.class));
            finish();
            return;
        }
        ScheduleStore store = ScheduleStore.get(this);
        if (store.takeUpgradeReset()) {
            // 课表刚被升级迁移清空，旧的课程提醒也要一并撤掉
            com.netessx.qutschedule.reminder.ReminderScheduler.sync(this);
            com.netessx.qutschedule.reminder.TodoReminderScheduler.sync(this);
        }
        // 首次启动先进引导：不设内容视图就直接跳走，避免主界面闪一下
        if (!store.data().prefs.onboarded) {
            startActivity(com.netessx.qutschedule.ui.OnboardingActivity.newIntent(this));
            finish();
            return;
        }
        // 每次启动对齐一次定时任务：换机恢复、清除数据后也能自动补排
        com.netessx.qutschedule.auto.AutoRefreshScheduler.reschedule(this);
        setContentView(R.layout.activity_main);
        // edge-to-edge 强制开启，底部导航条与状态栏要让出高度
        com.netessx.qutschedule.ui.Insets.applySystemBars(this,
                findViewById(R.id.root_container));

        FragmentManager fm = getSupportFragmentManager();
        if (savedInstanceState == null) {
            todayFragment = TodayFragment.newInstance();
            weekFragment = WeekFragment.newInstance();
            agendaFragment = AgendaFragment.newInstance();
            mineFragment = MineFragment.newInstance();
            fm.beginTransaction()
                    .add(R.id.fragment_container, mineFragment, TAG_MINE).hide(mineFragment)
                    .add(R.id.fragment_container, agendaFragment, TAG_AGENDA).hide(agendaFragment)
                    .add(R.id.fragment_container, weekFragment, TAG_SCHEDULE).hide(weekFragment)
                    .add(R.id.fragment_container, todayFragment, TAG_TODAY)
                    .commit();
        } else {
            // 旋转屏幕、进程重建时 FragmentManager 已经把四个 Fragment 恢复了。
            // 这里必须把它们取回来用；再 add 一次就会叠出两套页面，旧的静止、新的能动，也就是重影。
            todayFragment = (TodayFragment) fm.findFragmentByTag(TAG_TODAY);
            weekFragment = (WeekFragment) fm.findFragmentByTag(TAG_SCHEDULE);
            agendaFragment = (AgendaFragment) fm.findFragmentByTag(TAG_AGENDA);
            mineFragment = (MineFragment) fm.findFragmentByTag(TAG_MINE);
            currentTag = savedInstanceState.getString(KEY_TAB, TAG_TODAY);
            showOnly(currentTag);
        }

        BottomNavigationView nav = findViewById(R.id.bottom_nav);
        nav.setSelectedItemId(navIdOf(currentTag));
        nav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_schedule) {
                switchTo(TAG_SCHEDULE);
            } else if (id == R.id.nav_agenda) {
                switchTo(TAG_AGENDA);
            } else if (id == R.id.nav_mine) {
                switchTo(TAG_MINE);
            } else {
                switchTo(TAG_TODAY);
            }
            return true;
        });

        requestNotificationPermission();
        // 应用在前台时把常驻服务拉起来：后台进程没资格启动前台服务，只能在这里起
        LiveUpdateService.start(this);
        // 每次启动都查，只在新版本存在时才弹提示，失败静默忽略
        com.netessx.qutschedule.ui.UpdatePrompt.checkSilently(this);
        // 顺带拉一次公告，只有没看过的 id 才会弹
        com.netessx.qutschedule.ui.NoticePrompt.check(this);
        com.netessx.qutschedule.capture.QuickTodoNotifier.syncShortcut(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAll();
        // 刚从「安装未知应用」授权页回来：已授权就接着下载，没授权就把更新弹窗重新弹出来
        com.netessx.qutschedule.ui.UpdatePrompt.resumePending(this);
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        }
    }

    private void switchTo(String tag) {
        if (tag.equals(currentTag)) {
            return;
        }
        Fragment target = fm().findFragmentByTag(tag);
        Fragment from = fm().findFragmentByTag(currentTag);
        if (target == null) {
            return;
        }
        FragmentTransaction tx = fm().beginTransaction();
        if (from != null) {
            tx.hide(from);
        }
        tx.show(target).commit();
        currentTag = tag;
    }

    private FragmentManager fm() {
        return getSupportFragmentManager();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(KEY_TAB, currentTag);
    }

    /** 只显示当前页签，其余三个隐藏；重建后用它把可见性摆正。 */
    private void showOnly(String tag) {
        FragmentManager manager = fm();
        FragmentTransaction tx = manager.beginTransaction();
        for (String other : new String[]{TAG_TODAY, TAG_SCHEDULE, TAG_AGENDA, TAG_MINE}) {
            Fragment fragment = manager.findFragmentByTag(other);
            if (fragment == null) {
                continue;
            }
            if (other.equals(tag)) {
                tx.show(fragment);
            } else {
                tx.hide(fragment);
            }
        }
        tx.commit();
    }

    private int navIdOf(String tag) {
        if (TAG_SCHEDULE.equals(tag)) {
            return R.id.nav_schedule;
        }
        if (TAG_AGENDA.equals(tag)) {
            return R.id.nav_agenda;
        }
        if (TAG_MINE.equals(tag)) {
            return R.id.nav_mine;
        }
        return R.id.nav_today;
    }

    /** 打开课程编辑页；传入 null 表示新增。 */
    public void openEditor(Course course) {
        pageLauncher.launch(CourseEditActivity.intentFor(this, course));
    }

    /** 打开待办编辑页；传入 null 表示新增。 */
    public void openTodo(Todo todo) {
        pageLauncher.launch(TodoEditActivity.intentFor(this, todo));
    }

    public void openImport() {
        pageLauncher.launch(new Intent(this, ImportActivity.class));
    }

    public void openSettings() {
        pageLauncher.launch(new Intent(this, SettingsActivity.class));
    }

    /** 删除前确认，避免误触。 */
    public void confirmDelete(@NonNull final Course course) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.delete)
                .setMessage(getString(R.string.confirm_delete, course.name))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (dialog, which) -> {
                    ScheduleStore.get(this).removeCourse(course.id);
                    refreshAll();
                })
                .show();
    }

    /** 数据变化后刷新四个页面，并重建提醒与状态栏。 */
    public void refreshAll() {
        if (todayFragment != null) {
            todayFragment.refresh();
        }
        if (weekFragment != null) {
            weekFragment.refresh();
        }
        if (agendaFragment != null) {
            agendaFragment.refresh();
        }
        if (mineFragment != null) {
            mineFragment.refresh();
        }
        ReminderScheduler.sync(this);
        TodoReminderScheduler.sync(this);
        com.netessx.qutschedule.widget.TodoWidgetProvider.updateAll(this);
        LiveUpdateService.refresh(this);
        ScheduleWidgetProvider.updateAll(this);
    }
}
