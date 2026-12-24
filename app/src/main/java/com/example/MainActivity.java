package com.example;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModelProvider;
import android.net.VpnService;

import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.databinding.ActivityMainBinding;
import com.example.databinding.ItemAppRuleBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;

/**
 * Main View Controller for the Root Firewall.
 * Integrates MVVM design using FirewallViewModel to handle UI updates, search, and backup functions.
 */
public class MainActivity extends AppCompatActivity {
    private static final String TAG = "MainActivity";
    private static final int REQUEST_VPN = 1001;

    private ActivityMainBinding binding;
    private FirewallViewModel viewModel;
    private AppListAdapter adapter;
    private ArrayList<String> pendingVpnPackages = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        // Setup Custom Material Top Toolbar
        setSupportActionBar(binding.toolbar);

        // Initialize ViewModel
        viewModel = new ViewModelProvider(this).get(FirewallViewModel.class);

        // Initialize Recycler Adapter with high fast scrolling support
        adapter = new AppListAdapter(this);
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);

        // Bind LiveData state variables to UI
        setupObservers();

        // Bind UI action listeners
        setupActions();

        // Kick off root permission checks
        viewModel.authenticateRootStatus();
    }

    private void setupObservers() {
        // App Rules list live updates
        viewModel.getFilteredAppRules().observe(this, appRules -> {
            if (appRules == null || appRules.isEmpty()) {
                binding.recyclerView.setVisibility(View.GONE);
                binding.noAppsText.setVisibility(View.VISIBLE);
            } else {
                binding.noAppsText.setVisibility(View.GONE);
                binding.recyclerView.setVisibility(View.VISIBLE);
                adapter.setApps(appRules);
            }
        });

        // Loading Progress indicator updates
        viewModel.getIsLoading().observe(this, showLoading -> {
            boolean isLoading = showLoading != null && showLoading;
            binding.loadingLayout.setVisibility(isLoading ? View.VISIBLE : View.GONE);
        });

        // Root permissions state changes
        viewModel.getIsRootGranted().observe(this, rootGranted -> {
            boolean isGranted = rootGranted != null && rootGranted;
            // Get resolved color from material resource
            int color = ContextCompat.getColor(this, isGranted ? android.R.color.holo_green_dark : android.R.color.holo_red_dark);
            binding.statusBanner.setStrokeColor(color);
            binding.statusIcon.setColorFilter(color);
        });

        // Observe VPN Start Requests
        viewModel.getVpnStartRequest().observe(this, packages -> {
            if (packages != null) {
                Intent prepareIntent = VpnService.prepare(MainActivity.this);
                if (prepareIntent != null) {
                    pendingVpnPackages = packages;
                    startActivityForResult(prepareIntent, REQUEST_VPN);
                } else {
                    startVpnService(packages);
                }
                viewModel.clearVpnStartRequest();
            }
        });

        // Banner Status text updates
        viewModel.getStatusMessage().observe(this, msg -> {
            binding.statusText.setText(msg);
        });

        // Rule apply status messages
        viewModel.getOperationFinished().observe(this, success -> {
            if (success != null) {
                Toast.makeText(this, success ? "Firewall Rules Applied!" : "Failed to Apply Firewall Rules.", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void setupActions() {
        // Edit Search layout character changes listener
        binding.searchEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                viewModel.searchApps(s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        // Block All Button - Selects wifi and mobile block boxes for all filtered apps
        binding.btnBlockAll.setOnClickListener(v -> {
            viewModel.blockAllCurrentlyShown();
            Toast.makeText(this, "Marked all filtered apps as BLOCKED", Toast.LENGTH_SHORT).show();
        });

        // Allow All Button - Deselects wifi and mobile block boxes for all filtered apps
        binding.btnAllowAll.setOnClickListener(v -> {
            viewModel.allowAllCurrentlyShown();
            Toast.makeText(this, "Marked all filtered apps as ALLOWED", Toast.LENGTH_SHORT).show();
        });

        // Block Internet Button
        binding.btnBlockInternet.setOnClickListener(v -> {
            boolean blockAllByDefault = binding.cbSelectAll.isChecked();
            viewModel.applyRules(blockAllByDefault);
        });

        // Unblock Internet Button
        binding.btnUnblockInternet.setOnClickListener(v -> {
            viewModel.stopFirewallRules();
        });

        // Select All Default Block rule toggle
        binding.cbSelectAll.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked) {
                // If Select All is enabled, we put all showable into "blocked" visually in this mode
                viewModel.blockAllCurrentlyShown();
                Toast.makeText(this, "Whitelist mode: Uncheck any app to allow its internet access.", Toast.LENGTH_LONG).show();
            } else {
                viewModel.allowAllCurrentlyShown();
                Toast.makeText(this, "Blacklist mode: Check any app to block its internet access.", Toast.LENGTH_LONG).show();
            }
        });
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main_menu, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();

        if (id == R.id.action_refresh) {
            viewModel.refreshAppList();
            Toast.makeText(this, "Refreshing application inventory...", Toast.LENGTH_SHORT).show();
            return true;
        } else if (id == R.id.action_export) {
            showExportDialog();
            return true;
        } else if (id == R.id.action_import) {
            showImportDialog();
            return true;
        } else if (id == R.id.action_stop) {
            viewModel.stopFirewallRules();
            Toast.makeText(this, "Firewall rules cleared.", Toast.LENGTH_SHORT).show();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    /**
     * Dialog window showing the exported rules JSON string for easy sharing or copying.
     */
    private void showExportDialog() {
        String jsonPayload = viewModel.getExportPackage();
        if (jsonPayload.isEmpty()) {
            Toast.makeText(this, "No customized rules to export.", Toast.LENGTH_SHORT).show();
            return;
        }

        // Copy directly to system Clipboard first as high utility convenience
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = ClipData.newPlainText("Root Firewall Rules", jsonPayload);
        if (clipboard != null) {
            clipboard.setPrimaryClip(clip);
        }

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        builder.setTitle("Export Rules JSON");
        builder.setMessage("Your rules have been compiled and copied to the Clipboard.\n\nYou can also share this JSON configuration below:");

        // Include scrollable text viewer
        EditText input = new EditText(this);
        input.setText(jsonPayload);
        input.setFocusable(false);
        input.setTextIsSelectable(true);
        input.setPadding(32, 24, 32, 24);
        builder.setView(input);

        builder.setPositiveButton("Share", (dialog, which) -> {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_SUBJECT, "Root Firewall Backup");
            intent.putExtra(Intent.EXTRA_TEXT, jsonPayload);
            startActivity(Intent.createChooser(intent, "Share Rule Configuration"));
        });

        builder.setNegativeButton("Close", null);
        builder.show();
    }

    /**
     * Dialog window inviting the user to paste their rules JSON payload directly as text.
     */
    private void showImportDialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        builder.setTitle("Import Rules JSON");
        builder.setMessage("Paste your exported rules JSON string here:");

        TextInputLayout layout = new TextInputLayout(this);
        layout.setPadding(32, 16, 32, 16);
        TextInputEditText edit = new TextInputEditText(this);
        edit.setHint("Paste JSON here…");
        edit.setMinLines(5);
        layout.addView(edit);
        builder.setView(layout);

        builder.setPositiveButton("Import", (dialog, which) -> {
            String input = edit.getText() != null ? edit.getText().toString().trim() : "";
            if (input.isEmpty()) {
                Toast.makeText(this, "Input string is empty.", Toast.LENGTH_SHORT).show();
                return;
            }
            viewModel.importRuleset(input);
        });

        builder.setNegativeButton("Cancel", null);
        builder.show();
    }

    private void startVpnService(ArrayList<String> packages) {
        Intent intent = new Intent(this, FirewallVpnService.class);
        intent.setAction(FirewallVpnService.ACTION_START);
        intent.putStringArrayListExtra(FirewallVpnService.EXTRA_BLOCKED_PACKAGES, packages);
        startService(intent);
        Toast.makeText(this, "VPN Firewall Started! " + packages.size() + " apps blocked.", Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_VPN) {
            if (resultCode == RESULT_OK) {
                if (pendingVpnPackages != null) {
                    startVpnService(pendingVpnPackages);
                    pendingVpnPackages = null;
                }
            } else {
                Toast.makeText(this, "VPN Permission Denied. Cannot apply Firewall without Root.", Toast.LENGTH_LONG).show();
            }
        }
    }
}
