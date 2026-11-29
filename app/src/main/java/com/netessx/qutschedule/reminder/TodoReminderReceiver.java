package com.netessx.qutschedule.reminder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.netessx.qutschedule.capture.QuickTodoNotifier;
import com.netessx.qutschedule.data.ScheduleStore;
import com.netessx.qutschedule.model.Todo;

/** 待办截止提醒：闹钟触发后找到对应待办并发通知。 */
public class TodoReminderReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !TodoReminderScheduler.ACTION_TODO_REMIND.equals(intent.getAction())) {
            return;
        }
        String id = intent.getStringExtra(TodoReminderScheduler.EXTRA_TODO_ID);
        if (id == null || id.isEmpty()) {
            return;
        }
        Todo target = null;
        for (Todo todo : ScheduleStore.get(context).data().todos) {
            if (todo != null && id.equals(todo.id)) {
                target = todo;
                break;
            }
        }
        if (target == null || target.done) {
            return;
        }
        QuickTodoNotifier.notifyReminder(context, target);
        TodoReminderScheduler.sync(context);
    }
}
