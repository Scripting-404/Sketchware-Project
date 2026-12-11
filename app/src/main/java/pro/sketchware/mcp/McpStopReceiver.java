package pro.sketchware.mcp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Stops the explicitly user-started MCP foreground service from its notification action. */
public final class McpStopReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        context.stopService(new Intent(context, McpRuntimeService.class));
    }
}
