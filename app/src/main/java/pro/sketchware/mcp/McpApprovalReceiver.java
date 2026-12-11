package pro.sketchware.mcp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Handles the Allow / Deny buttons of an approval notification. */
public final class McpApprovalReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        int id = intent.getIntExtra(McpApproval.EXTRA_ID, -1);
        if (id < 0) return;
        McpApproval.resolve(context, id, McpApproval.ACTION_ALLOW.equals(intent.getAction()));
    }
}
