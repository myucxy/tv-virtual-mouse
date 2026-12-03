package io.github.livingroomcontrols;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.graphics.Region;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

final class AccessibilityPointer {
    private static final int MAX_DEPTH = 24;
    private static final int MAX_NODES = 160;

    private AccessibilityPointer() {}

    static boolean click(AccessibilityService service, int x, int y, boolean longPress) {
        Region region = new Region();
        int action = longPress ? AccessibilityNodeInfo.ACTION_LONG_CLICK : AccessibilityNodeInfo.ACTION_CLICK;
        for (AccessibilityWindowInfo window : service.getWindows()) {
            int type = window.getType();
            if (type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
            window.getRegionInScreen(region);
            if (!region.contains(x, y)) continue;
            // A dialog or keyboard above the app owns this coordinate, even when it has no clickable node.
            return clickNode(window.getRoot(), new Hit(x, y, action), 0);
        }
        return clickNode(service.getRootInActiveWindow(), new Hit(x, y, action), 0);
    }

    private static boolean clickNode(AccessibilityNodeInfo node, Hit hit, int depth) {
        if (node == null || hit.remaining-- <= 0 || depth > MAX_DEPTH || !node.isVisibleToUser()) return false;
        node.getBoundsInScreen(hit.bounds);
        if (!hit.bounds.contains(hit.x, hit.y)) return false;
        for (int i = node.getChildCount() - 1; i >= 0 && hit.remaining > 0; i--) {
            if (clickNode(node.getChild(i), hit, depth + 1)) return true;
        }
        return node.isEnabled() && node.getActionList().stream().anyMatch(action -> action.getId() == hit.action)
                && node.performAction(hit.action);
    }

    private static final class Hit {
        final int x;
        final int y;
        final int action;
        final Rect bounds = new Rect();
        int remaining = MAX_NODES;

        Hit(int x, int y, int action) {
            this.x = x;
            this.y = y;
            this.action = action;
        }
    }
}
