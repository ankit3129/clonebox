package io.clonebox;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Renders the app list on both sides of the profile boundary. */
final class AppAdapter extends BaseAdapter {

    interface Listener {
        void onPrimary(InstalledApp app);

        void onRemove(InstalledApp app);
    }

    private static final int TYPE_APP = 0;
    private static final int TYPE_MESSAGE = 1;

    private final Context context;
    private final LayoutInflater inflater;
    private final Listener listener;
    private final List<InstalledApp> items = new ArrayList<>();
    private final Set<String> inProfile = new HashSet<>();

    private boolean profileMode;

    AppAdapter(Context context, Listener listener) {
        this.context = context;
        this.inflater = LayoutInflater.from(context);
        this.listener = listener;
    }

    void submit(List<InstalledApp> apps, boolean profileMode, Set<String> inProfile) {
        this.items.clear();
        this.items.addAll(apps);
        this.profileMode = profileMode;
        this.inProfile.clear();
        if (inProfile != null) {
            this.inProfile.addAll(inProfile);
        }
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public InstalledApp getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        InstalledApp app = items.get(position);
        return app.packageName == null ? 0 : app.packageName.hashCode();
    }

    @Override
    public int getViewTypeCount() {
        return 2;
    }

    @Override
    public int getItemViewType(int position) {
        return items.get(position).isMessage() ? TYPE_MESSAGE : TYPE_APP;
    }

    @Override
    public boolean isEnabled(int position) {
        return !items.get(position).isMessage();
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        final InstalledApp app = items.get(position);

        if (app.isMessage()) {
            TextView message = (TextView) convertView;
            if (message == null) {
                message = (TextView) inflater.inflate(R.layout.item_message, parent, false);
            }
            message.setText(app.label);
            return message;
        }

        View view = convertView;
        if (view == null) {
            view = inflater.inflate(R.layout.item_app, parent, false);
        }

        ImageView icon = view.findViewById(R.id.icon);
        TextView label = view.findViewById(R.id.label);
        TextView sub = view.findViewById(R.id.sub);
        TextView primary = view.findViewById(R.id.action_primary);
        TextView secondary = view.findViewById(R.id.action_secondary);

        icon.setImageDrawable(app.icon);

        label.setText(app.label);

        boolean cloned = inProfile.contains(app.packageName);
        boolean openInstead = profileMode || cloned;

        sub.setText(profileMode
                ? context.getString(R.string.sub_clone)
                : app.packageName);

        primary.setText(openInstead ? R.string.action_open : R.string.action_clone);
        primary.setTextColor(context.getColor(openInstead ? R.color.ink : R.color.accent));
        primary.setBackgroundResource(
                openInstead ? R.drawable.bg_button_outline : R.drawable.bg_pill);

        secondary.setVisibility(profileMode ? View.VISIBLE : View.GONE);

        View.OnClickListener primaryClick = v -> listener.onPrimary(app);
        view.setOnClickListener(primaryClick);
        primary.setOnClickListener(primaryClick);
        secondary.setOnClickListener(v -> listener.onRemove(app));

        return view;
    }
}
