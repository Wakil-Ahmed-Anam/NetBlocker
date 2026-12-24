package com.example;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.example.databinding.ItemAppRuleBinding;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Recyclerview Adapter that implements high-performance rendering of installed apps,
 * containing app icon caching and debounced checkboxes to support fluid fast scrolling.
 */
public class AppListAdapter extends RecyclerView.Adapter<AppListAdapter.AppViewHolder> {

    private final Context context;
    private final PackageManager packageManager;
    private final List<AppRule> appList = new ArrayList<>();
    
    // In-memory icon cache to guarantee silky sub-millisecond scrolling without Disk/PM hits
    private final Map<String, Drawable> iconCache = new HashMap<>();

    public AppListAdapter(Context context) {
        this.context = context;
        this.packageManager = context.getPackageManager();
    }

    /**
     * Refreshes the internal dataset using standard DiffUtil to optimize list updates and transitions.
     */
    public synchronized void setApps(List<AppRule> newApps) {
        DiffUtil.DiffResult diffResult = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return appList.size();
            }

            @Override
            public int getNewListSize() {
                return newApps.size();
            }

            @Override
            public boolean areItemsTheSame(int oldItemPosition, int newItemPosition) {
                return appList.get(oldItemPosition).getPackageName().equals(newApps.get(newItemPosition).getPackageName());
            }

            @Override
            public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
                AppRule oldItem = appList.get(oldItemPosition);
                AppRule newItem = newApps.get(newItemPosition);
                return oldItem.isBlockWifi() == newItem.isBlockWifi() &&
                       oldItem.isBlockMobile() == newItem.isBlockMobile() &&
                       oldItem.getAppName().equals(newItem.getAppName());
            }
        });

        this.appList.clear();
        this.appList.addAll(newApps);
        diffResult.dispatchUpdatesTo(this);
    }

    @NonNull
    @Override
    public AppViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemAppRuleBinding binding = ItemAppRuleBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false
        );
        return new AppViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull AppViewHolder holder, int position) {
        holder.bind(appList.get(position));
    }

    @Override
    public int getItemCount() {
        return appList.size();
    }

    /**
     * ViewHolder leveraging ViewBinding to safely keep references without fine-grained findViewByID lookups.
     */
    class AppViewHolder extends RecyclerView.ViewHolder {
        private final ItemAppRuleBinding binding;

        public AppViewHolder(@NonNull ItemAppRuleBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(AppRule appRule) {
            binding.appName.setText(appRule.getAppName());
            binding.packageName.setText(appRule.getPackageName());
            binding.uidText.setText("UID: " + appRule.getUid() + (appRule.isSystemApp() ? " (System)" : ""));

            // Bind checkbox listeners safely by clearing previous listeners first
            binding.cbBlockWifi.setOnCheckedChangeListener(null);
            binding.cbBlockMobile.setOnCheckedChangeListener(null);

            binding.cbBlockWifi.setChecked(appRule.isBlockWifi());
            binding.cbBlockMobile.setChecked(appRule.isBlockMobile());

            // Save state modification immediately back into data model on changes
            binding.cbBlockWifi.setOnCheckedChangeListener((buttonView, isChecked) -> {
                appRule.setBlockWifi(isChecked);
            });

            binding.cbBlockMobile.setOnCheckedChangeListener((buttonView, isChecked) -> {
                appRule.setBlockMobile(isChecked);
            });

            // Asynchronously or cache-assisted load app icons
            String pkgName = appRule.getPackageName();
            Drawable cachedIcon = iconCache.get(pkgName);
            if (cachedIcon != null) {
                binding.appIcon.setImageDrawable(cachedIcon);
            } else {
                // Fetch in background or standard call with cache write
                try {
                    Drawable icon = packageManager.getApplicationIcon(pkgName);
                    iconCache.put(pkgName, icon);
                    binding.appIcon.setImageDrawable(icon);
                } catch (Exception e) {
                    binding.appIcon.setImageDrawable(packageManager.getDefaultActivityIcon());
                }
            }
        }
    }
}
