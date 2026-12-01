package kr.ac.kookmin.seatforecast.account.ui;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.widget.ImageViewCompat;

import java.util.List;

import kr.ac.kookmin.seatforecast.account.Account;
import kr.ac.kookmin.seatforecast.account.Callback;
import kr.ac.kookmin.seatforecast.account.R;
import kr.ac.kookmin.seatforecast.account.data.Stops;
import kr.ac.kookmin.seatforecast.account.feedback.FeedbackAccuracy;
import kr.ac.kookmin.seatforecast.account.feedback.FeedbackRecord;
import kr.ac.kookmin.seatforecast.account.feedback.FeedbackRepository;
import kr.ac.kookmin.seatforecast.account.feedback.FeedbackRequest;

/** 마이페이지 > 탑승 피드백 기록 (Firestore users/{uid}/feedback, 최신순) */
public class FeedbackHistoryActivity extends AppCompatActivity {

    private static final int HISTORY_LIMIT = 100;

    private final FeedbackRepository feedback = new FeedbackRepository();

    private TextView summary;
    private LinearLayout list;
    private ProgressBar progress;
    private android.widget.Button writeButton;
    private FeedbackRecord latest;

    private final ActivityResultLauncher<Intent> write = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), r -> load());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!Account.isSignedIn()) {
            finish();
            return;
        }
        setContentView(R.layout.account_activity_feedback_history);
        if (getSupportActionBar() != null) getSupportActionBar().setDisplayHomeAsUpEnabled(true);

        summary = findViewById(R.id.account_history_summary);
        list = findViewById(R.id.account_feedback_list);
        progress = findViewById(R.id.account_progress);
        // FeedbackActivity 는 노선 · 정류장 없이 열면 바로 닫힘 — 가장 최근에 남긴 버스로 다시 남기기,
        // 기록이 없으면 추천 카드에서 남기라고 안내 (확률은 지금 앱이 보여 준 값이 아니므로 보내지 않음)
        writeButton = findViewById(R.id.account_feedback_write);
        writeButton.setOnClickListener(v -> {
            if (latest == null) {
                Toast.makeText(this, R.string.account_feedback_need_option, Toast.LENGTH_LONG).show();
                return;
            }
            write.launch(FeedbackActivity.newIntent(this, latest.route, latest.stopId, latest.stopName, null));
        });
        load();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    private void load() {
        progress.setVisibility(View.VISIBLE);
        feedback.loadHistory(HISTORY_LIMIT, new Callback<List<FeedbackRecord>>() {
            @Override
            public void onSuccess(List<FeedbackRecord> records) {
                progress.setVisibility(View.GONE);
                int[] stats = FeedbackRecord.monthStats(records, FeedbackRequest.today().substring(0, 7));
                summary.setText(getString(R.string.account_menu_history_sub, stats[0], stats[1]));
                showAccuracy(FeedbackAccuracy.of(records));
                bindWrite(records);
                list.removeAllViews();
                if (records.isEmpty()) {
                    addEmpty();
                    return;
                }
                LayoutInflater inflater = LayoutInflater.from(FeedbackHistoryActivity.this);
                for (FeedbackRecord r : records) list.addView(row(inflater, r));
            }

            @Override
            public void onError(String message) {
                progress.setVisibility(View.GONE);
                summary.setText(message);
            }
        });
    }

    /** '탑승 결과 남기기' 버튼 — 가장 최근 기록(노선 · 정류장이 있는 것)의 버스로, 없으면 기본 문구 */
    private void bindWrite(List<FeedbackRecord> records) {
        latest = null;
        for (FeedbackRecord r : records) {
            if (r.route != null && !r.route.isEmpty() && r.stopId != null && !r.stopId.isEmpty()) {
                latest = r;
                break;
            }
        }
        writeButton.setText(latest == null ? getString(R.string.account_feedback_write)
                : getString(R.string.account_feedback_write_again, latest.route, latest.stopLabel()));
    }

    /** 14주차: 앱이 말한 확률 구간별로 실제로 몇 번 탔는지 (확률이 있는 기록이 없으면 숨김) */
    private void showAccuracy(FeedbackAccuracy a) {
        TextView view = findViewById(R.id.account_history_accuracy);
        if (a.total == 0) {
            view.setVisibility(View.GONE);
            return;
        }
        int[] titles = {R.string.account_accuracy_high, R.string.account_accuracy_mid, R.string.account_accuracy_low};
        StringBuilder sb = new StringBuilder(getString(R.string.account_accuracy_title, a.total));
        for (int i = 0; i < titles.length; i++) {
            if (a.buckets[i][0] == 0) continue;
            sb.append('\n').append(getString(titles[i], a.buckets[i][0], a.buckets[i][1]));
        }
        sb.append('\n').append(getString(R.string.account_accuracy_mean,
                Math.round(a.meanPredicted * 100), Math.round(a.boardedRate * 100)));
        view.setText(sb);
        view.setVisibility(View.VISIBLE);
    }

    private View row(LayoutInflater inflater, FeedbackRecord r) {
        View row = inflater.inflate(R.layout.account_item_feedback_row, list, false);
        int color = getColor(r.boarded ? R.color.account_boarded : R.color.account_not_boarded);

        ImageView icon = row.findViewById(R.id.account_feedback_icon);
        icon.setImageResource(r.boarded ? R.drawable.account_ic_check : R.drawable.account_ic_close);
        ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(color));

        ((TextView) row.findViewById(R.id.account_feedback_title)).setText(
                r.route + " · " + r.stopLabel());
        StringBuilder sub = new StringBuilder(r.date == null ? "" : r.date);
        if (r.predictedProb != null) {
            sub.append(" · ").append(getString(R.string.account_feedback_prob_tag, Math.round(r.predictedProb * 100)));
        }
        if (r.rejected) sub.append(" · ").append(getString(R.string.account_feedback_rejected_tag));
        else if (!r.sent) sub.append(" · ").append(getString(R.string.account_feedback_pending_tag));
        if (r.memo != null && !r.memo.isEmpty()) sub.append(" · ").append(r.memo);
        ((TextView) row.findViewById(R.id.account_feedback_sub)).setText(sub);

        TextView result = row.findViewById(R.id.account_feedback_result);
        result.setText(r.boarded ? R.string.account_boarded : R.string.account_not_boarded);
        result.setTextColor(color);
        return row;
    }

    private void addEmpty() {
        TextView t = new TextView(this);
        t.setText(R.string.account_feedback_empty);
        t.setTextColor(getColor(R.color.account_muted));
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        t.setPadding(pad, pad, pad, pad);
        list.addView(t);
    }
}
