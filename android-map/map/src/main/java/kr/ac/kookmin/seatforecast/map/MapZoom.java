package kr.ac.kookmin.seatforecast.map;

import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Button;
import com.kakao.vectormap.KakaoMap;
import com.kakao.vectormap.GestureType;
import com.kakao.vectormap.camera.CameraUpdateFactory;

final class MapZoom {
    static void attach(FrameLayout container, KakaoMap map) {
        map.setGestureEnable(GestureType.Pan, true);
        map.setGestureEnable(GestureType.Zoom, true);
        map.setGestureEnable(GestureType.OneFingerDoubleTap, true);
        map.setGestureEnable(GestureType.TwoFingerSingleTap, true);
        float density = container.getResources().getDisplayMetrics().density;
        int size = Math.round(48 * density), margin = Math.round(8 * density);
        LinearLayout controls = new LinearLayout(container.getContext());
        for (int change : new int[]{-1, 1}) {
            Button button = new Button(container.getContext());
            button.setText(change > 0 ? "+" : "−");
            button.setTextSize(23);
            button.setPadding(0, 0, 0, 0);
            button.setBackgroundResource(R.drawable.map_bg_fab);
            button.setTextColor(RouteUi.INK);
            button.setContentDescription(change > 0 ? "지도 확대" : "지도 축소");
            button.setOnClickListener(v -> {
                int level = Math.max(map.getMinZoomLevel(), Math.min(map.getMaxZoomLevel(), map.getZoomLevel() + change));
                map.moveCamera(CameraUpdateFactory.zoomTo(level));
                button.announceForAccessibility("지도 확대 수준 " + level);
            });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(size, size);
            bp.setMarginStart(margin / 2);
            controls.addView(button, bp);
        }
        FrameLayout.LayoutParams pos = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        pos.setMargins(margin, margin, margin, 0);
        controls.setElevation(3 * density);
        container.addView(controls, pos);
    }

    private MapZoom() {}
}
