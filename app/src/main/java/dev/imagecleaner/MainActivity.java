package dev.imagecleaner;

import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import java.io.IOException;
import java.util.function.Consumer;

public final class MainActivity extends MediaScreen {
    private static final int PICK = 20, TREE = 21, ACCESS = 22, ZIP_PICK = 23;
    private static final String[] TABS = {"Library", "Folders", "Copies", "Vault"};
    private static final int[] ICONS = {R.drawable.gallery, R.drawable.folder,
            R.drawable.copies, R.drawable.vault};
    private static final String[] ORDER = {"Newest first", "Largest first", "Name", "Oldest first"};
    private static final String[] TYPE = {"All media", "Photos", "Videos", "Thumbnail folders"};
    private Library.Index index = new Library.Index();
    private MediaGrid grid;
    private FileActions actions;
    private LinearLayout navigation, empty, header;
    private EditText search;
    private TextView heading, summary;
    private ProgressBar loading;
    private int tab, order, type;
    private String folder;
    private List<MediaItem> selected;
    private Copies.Result duplicates;
    private CancellationSignal scan;
    private boolean ready, compact;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        compact = getResources().getConfiguration().screenHeightDp < 480;
        header = row();
        pad(header, 8, compact ? 0 : 6);
        root.addView(header);
        search = new EditText(this);
        search.setHint("File, folder, format or app");
        search.setSingleLine();
        search.setSaveEnabled(false);
        search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        search.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_ACTION_SEARCH);
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int count, int after) {}
            public void onTextChanged(CharSequence s, int st, int before, int count) {}
            public void afterTextChanged(Editable s) { display(true); }
        });
        LinearLayout tools = row();
        pad(tools, 16, compact ? 0 : 4);
        LinearLayout stats = column();
        heading = single("Library", 25, TEXT);
        stats.addView(heading);
        summary = label("", 13, MUTED);
        if (!compact) stats.addView(summary);
        fill(tools, stats);
        tools.addView(tool(R.drawable.sort, "Filter and sort", this::sort));
        gap(tools, 6);
        tools.addView(button("Inspect", R.drawable.scan, true, this::pick));
        root.addView(tools);
        loading = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        loading.setIndeterminate(true);
        root.addView(loading, MATCH, dp(8));
        grid = new MediaGrid(this, this::selectionChanged);
        empty = column();
        empty.setGravity(Gravity.CENTER);
        pad(empty, 28, 16);
        ScrollView placeholder = new ScrollView(this);
        placeholder.setFillViewport(true);
        placeholder.addView(empty);
        FrameLayout content = new FrameLayout(this);
        content.addView(grid);
        content.addView(placeholder);
        fill(root, content);
        actions = new FileActions(this, false, () -> act(false), () -> act(true));
        navigation = row();
        navigation.setBackgroundColor(PANEL);
        root.addView(navigation);
        homeBar();
        navigation();
        if (!getPreferences(0).getBoolean("limitsRead", false)) {
            show(dialog("Before you start").setMessage("Only grant access to files you want to inspect. "
                    + "Previews stay in memory. Opening remote files can download data through your provider.\n\n"
                    + LIMITS + "\n\nVault keys live on this device. Uninstalling or clearing app data can destroy access.")
                    .setCancelable(false).setPositiveButton("Continue", (d, i) -> {
                        getPreferences(0).edit().putBoolean("limitsRead", true).apply();
                        ready = true;
                        refresh();
                        if (state == null) incoming(getIntent());
                    }).setNegativeButton("Exit", (d,i) -> finish()));
        } else {
            ready = true;
            if (state == null) incoming(getIntent());
        }
    }

    private void incoming(Intent intent) {
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Parcelable shared = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (shared instanceof Uri uri) inspect(uri);
        }
        else if (Intent.ACTION_VIEW.equals(intent.getAction())) inspect(intent.getData());
    }

    private void act(boolean hide) {
        List<MediaItem> files = grid.selection();
        if (files.isEmpty()) {
            toast("Tap photos or videos to select them first.");
            return;
        }
        if (!hide) {
            review(files, false);
            return;
        }
        List<MediaItem> snapshot = List.copyOf(files);
        show(dialog("Hide or compress").setItems(
                new String[]{"Save password-protected ZIP", "Move to device vault"}, (d, i) -> {
                    if (i == 0) exportZip(snapshot);
                    else review(snapshot, true);
                }));
    }

    private void openZip() {
        launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,
                        new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"}),
                ZIP_PICK);
    }

    private void exportZip(List<MediaItem> files) {
        passwordDialog("Save password-protected ZIP",
                "Archive " + files.size() + (files.size() == 1 ? " selected item" : " selected items")
                        + " in " + ZipArchives.LOCATION + ". Originals stay in place. "
                        + "The password protects file contents, not ZIP entry names. Image Cleaner will not save it.",
                "Save ZIP", true, password -> task("Creating password-protected ZIP…", false, stop -> {
                    try {
                        return ZipArchives.export(library, files, password);
                    } catch (IOException | SecurityException e) {
                        throw new UserError("Could not save the ZIP. Check file access and free space. Originals were not changed.");
                    } finally {
                        Arrays.fill(password, '\0');
                    }
                }, saved -> note("ZIP saved", ZipArchives.LOCATION + saved.name()
                        + "\n\nOriginals were kept. Opening the files requires the ZIP password.")));
    }

    private void restoreZip(Uri uri) {
        passwordDialog("Unhide from ZIP",
                "Restore photos and videos to shared storage, where gallery and backup apps may see them. "
                        + "The ZIP stays in place.",
                "Restore files", false, password -> task("Restoring photos and videos…", false, stop -> {
                    try {
                        return ZipArchives.restore(library, uri, password);
                    } catch (IOException | SecurityException e) {
                        throw new UserError("Could not restore this ZIP. Check the password, archive and free space. The ZIP was kept.");
                    } finally {
                        Arrays.fill(password, '\0');
                    }
                }, files -> {
                    refresh();
                    note("ZIP restored", files.size() + (files.size() == 1 ? " item" : " items")
                            + " restored to Pictures/Image Cleaner or Movies/Image Cleaner. The ZIP was kept.");
                }));
    }

    private EditText zipPassword(String hint) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine();
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return field;
    }

    private void passwordDialog(String title, String message, String button, boolean newPassword,
                                Consumer<char[]> accepted) {
        if (current != null) return;
        LinearLayout fields = column();
        pad(fields, 24, 0);
        EditText password = zipPassword("ZIP password");
        fields.addView(password);
        EditText repeat = newPassword ? zipPassword("Confirm password") : null;
        if (repeat != null) fields.addView(repeat);
        AlertDialog prompt = show(dialog(title).setMessage(message).setView(fields)
                .setNegativeButton("Cancel", null).setPositiveButton(button, null));
        prompt.setOnDismissListener(d -> {
            password.getText().clear();
            if (repeat != null) repeat.getText().clear();
        });
        prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Editable value = password.getText();
            if (value.length() == 0) {
                password.setError("Enter a password");
                return;
            }
            if (repeat != null && !TextUtils.equals(value, repeat.getText())) {
                repeat.setError("Passwords don’t match");
                return;
            }
            char[] chars = new char[value.length()];
            value.getChars(0, value.length(), chars, 0);
            prompt.dismiss();
            if (current == null) accepted.accept(chars);
            else Arrays.fill(chars, '\0');
        });
    }

    @Override void onFilesChanged() {
        grid.clearSelection();
        refresh();
    }

    private void selectionChanged() {
        List<MediaItem> files = grid.selection();
        actions.count(files.size());
        if (files.isEmpty()) {
            if (search.getParent() == null) {
                if (search.length() > 0) showSearch();
                else homeBar();
            }
            return;
        }
        if (search.getParent() != null)
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
        header.removeAllViews();
        header.addView(tool(R.drawable.close, "Clear selection", grid::clearSelection));
        fill(header, single(files.size() + " selected", 20, TEXT));
        if (files.size() == 1) {
            header.addView(button("Info", R.drawable.scan, false, () -> inspect(files.get(0))));
        }
    }

    private void homeBar() {
        header.removeAllViews();
        if (selected != null) {
            header.addView(tool(R.drawable.back, "Back to groups", this::leaveGroup));
        } else {
            ImageView mark = new ImageView(this);
            mark.setImageResource(R.drawable.mark);
            mark.setBackground(shape(SELECT, 13));
            mark.setClipToOutline(true);
            header.addView(mark, dp(38), dp(38));
            gap(header, 9);
        }
        fill(header, single("Image Cleaner", 20, TEXT));
        header.addView(tool(R.drawable.search, "Search", this::searchBar));
        header.addView(tool(R.drawable.source, "Access and settings", this::sources));
    }

    private void showSearch() {
        header.removeAllViews();
        header.addView(tool(R.drawable.back, "Close search", this::endSearch));
        fill(header, search);
    }

    private void searchBar() {
        showSearch();
        search.requestFocus();
        getSystemService(InputMethodManager.class).showSoftInput(search, 0);
    }

    private void endSearch() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.setText("");
        homeBar();
    }

    private void navigation() {
        navigation.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            int dest = i;
            int color = tab == i ? MINT : MUTED;
            LinearLayout box = column();
            box.setGravity(Gravity.CENTER);
            pad(box, 0, compact ? 0 : 9);
            ImageView icon = symbol(ICONS[i], color);
            if (tab == i) icon.setBackground(shape(SELECT, 18));
            pad(icon, 12, 4);
            box.addView(icon, dp(56), dp(32));
            gap(box, 3);
            box.addView(label(TABS[i], 12, color), WRAP, WRAP);
            click(box, () -> {
                if (dest == 3) {
                    grid.clearSelection();
                    startActivity(new Intent(this, VaultActivity.class));
                    return;
                }
                if (dest == 2 && tab == 2 && selected == null && duplicates != null) {
                    compare();
                    return;
                }
                tab = dest;
                leaveGroup();
                navigation();
            });
            fill(navigation, box);
        }
    }

    private void leaveGroup() {
        selected = null;
        folder = null;
        endSearch();
        display(true);
    }

    @Override public void onBackPressed() {
        if (!grid.selection().isEmpty()) grid.clearSelection();
        else if (search.getParent() != null || search.length() != 0) endSearch();
        else if (selected != null) leaveGroup();
        else if (tab != 0) { tab = 0; navigation(); display(true); }
        else super.onBackPressed();
    }

    @Override protected void onStart() {
        super.onStart();
        grid.resume();
        if (ready) refresh();
    }

    private void refresh() {
        if (scan != null) scan.cancel();
        CancellationSignal stop = new CancellationSignal();
        scan = stop;
        loading.setVisibility(View.VISIBLE);
        worker.execute(() -> {
            try {
                Library.Index updated = library.scan(stop);
                post(() -> {
                    if (stop.isCanceled()) return;
                    loading.setVisibility(View.INVISIBLE);
                    if (!same(index.items, updated.items)) {
                        grid.clearSelection();
                        duplicates = null;
                        if (tab == 2) { selected = null; folder = null; }
                    }
                    index = updated;
                    if (selected != null && tab == 1) {
                        selected = new ArrayList<>();
                        for (MediaItem p : index.items) if (p.location().equals(folder)) selected.add(p);
                    }
                    display(false);
                });
            } catch (OperationCanceledException ignored) {}
        });
    }

    private boolean same(List<MediaItem> a, List<MediaItem> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            MediaItem x = a.get(i), y = b.get(i);
            if (!x.uri.equals(y.uri) || x.modified != y.modified || x.size != y.size
                    || !x.identity().equals(y.identity())) return false;
        }
        return true;
    }

    private void sort() {
        ArrayList<String> choices = new ArrayList<>();
        for (int i = 0; i < TYPE.length; i++) choices.add((type == i ? "✓  " : "     ") + TYPE[i]);
        for (int i = 0; i < ORDER.length; i++) choices.add((order == i ? "✓  " : "     ") + ORDER[i]);
        show(dialog("Show and sort").setItems(choices.toArray(new String[0]), (d, i) -> {
            if (i < TYPE.length) type = i;
            else order = i - TYPE.length;
            display(true);
        }));
    }

    private boolean accept(MediaItem p) {
        if (!p.matches(search.getText().toString())) return false;
        return switch (type) {
            case 1 -> !p.video();
            case 2 -> p.video();
            case 3 -> p.location().toLowerCase(Locale.ROOT).contains("thumb");
            default -> true;
        };
    }

    private void display(boolean reset) {
        boolean albums = tab != 0 && selected == null;
        String title = selected != null ? folder : TABS[tab];
        heading.setText(type == 0 ? title : TYPE[type]);
        List<MediaItem> shown = new ArrayList<>();
        for (MediaItem p : selected != null ? selected : index.items) if (accept(p)) shown.add(p);
        Comparator<MediaItem> byDate = Comparator.comparingLong(p -> p.modified);
        shown.sort(switch (order) {
            case 1 -> Comparator.<MediaItem>comparingLong(p -> p.size).reversed();
            case 2 -> Comparator.comparing(p -> p.name, String.CASE_INSENSITIVE_ORDER);
            case 3 -> byDate;
            default -> byDate.reversed();
        });
        List<MediaGrid.Tile> tiles = new ArrayList<>();
        if (!albums) {
            for (MediaItem p : shown) tiles.add(new MediaGrid.Tile(p, p.name, size(p.size), () -> inspect(p)));
        } else if (tab == 1) {
            Map<String,List<MediaItem>> groups = new LinkedHashMap<>();
            for (MediaItem p : shown) groups.computeIfAbsent(p.location(), k -> new ArrayList<>()).add(p);
            for (List<MediaItem> group : groups.values()) addGroup(tiles, group, group.get(0).folderName());
        } else if (duplicates != null) {
            for (List<MediaItem> group : duplicates.groups) {
                if (group.stream().anyMatch(this::accept)) addGroup(tiles, group, group.size() + " matches");
            }
        }
        long total = 0;
        for (MediaItem p : shown) total += Math.max(0, p.size);
        String info = shown.size() + " items · " + size(total) + "\n" + library.coverage() + index.warning();
        if (index.items.isEmpty() && library.coverage().equals("Limited access") && library.trees().isEmpty())
            info = "No folders connected";
        if (albums && tab == 2 && duplicates != null)
            info = tiles.size() + " groups · " + (duplicates.unreadable + index.skipped) + " skipped\nTap Copies to rescan";
        if (!albums && !tiles.isEmpty()) info += "\nTap to select · Hold for info";
        summary.setText(info);
        grid.display(tiles, albums, reset);
        actions.bar.setVisibility(albums ? View.GONE : View.VISIBLE);
        selectionChanged();
        ((View) empty.getParent()).setVisibility(tiles.isEmpty() ? View.VISIBLE : View.GONE);
        if (tiles.isEmpty()) emptyState();
    }

    private void addGroup(List<MediaGrid.Tile> tiles, List<MediaItem> items, String title) {
        MediaItem p = items.get(0);
        long total = 0;
        for (MediaItem x : items) total += Math.max(0, x.size);
        String subtitle = tab == 1 ? items.size() + " items · " + size(total) : size(p.size) + " each";
        tiles.add(new MediaGrid.Tile(p, title, subtitle, () -> {
            selected = items;
            folder = tab == 1 ? p.location() : title;
            type = 0;
            endSearch();
            display(true);
        }));
    }

    private void emptyState() {
        empty.removeAllViews();
        boolean copies = tab == 2 && selected == null;
        boolean none = index.items.isEmpty();
        ImageView badge = symbol(copies ? R.drawable.copies : R.drawable.shield, MINT);
        pad(badge, 18, 18);
        badge.setBackground(shape(SELECT, 25));
        empty.addView(badge, dp(80), dp(80));
        gap(empty, 20);
        String title = none ? "Find your files" : copies && duplicates == null
                ? "Find exact copies" : "No matches here";
        String text = none ? "Choose which photos and videos to show. Add a folder to look beyond the system gallery."
                : copies ? "Compare accessible photos and videos by content. Linked providers may download files. "
                + "Resized, edited or redacted copies may differ." : "Try another folder or clear your filters.";
        TextView line = label(title, 24, TEXT);
        line.setGravity(Gravity.CENTER);
        empty.addView(line);
        gap(empty, 10);
        TextView description = label(text, 16, MUTED);
        description.setGravity(Gravity.CENTER);
        empty.addView(description);
        gap(empty, 24);
        if (none) {
            empty.addView(button("Allow media access", R.drawable.gallery, true, this::access));
            gap(empty, 10);
            empty.addView(button("Add a folder", R.drawable.folder, false, this::tree));
        } else if (copies) {
            empty.addView(button("Compare files", R.drawable.copies, true, this::compare));
        } else {
            empty.addView(button("Reset view", 0, true, () -> { type = 0; leaveGroup(); }));
        }
    }

    private void compare() {
        List<MediaItem> items = index.items;
        task("Comparing accessible files…", true, stop -> Copies.find(items, p -> library.open(p.uri),
                null, null, stop, i -> {
                    if ((i & 31) == 0) progress("Checking " + i + " of " + items.size());
                }), result -> {
            duplicates = result;
            type = 0;
            leaveGroup();
        });
    }

    private void access() { requestPermissions(Library.permissions(), ACCESS); }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == ACCESS) refresh();
    }

    private void pick() {
        String[] options = Build.VERSION.SDK_INT >= 33
                ? new String[]{"Browse files and providers", "Android photo picker"} : new String[]{"Browse files and providers"};
        show(dialog("Inspect a photo or video").setItems(options, (d, i) -> {
            Intent intent = i == 1 && Build.VERSION.SDK_INT >= 33 ? new Intent(MediaStore.ACTION_PICK_IMAGES)
                    : new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
            launch(intent, PICK);
        }));
    }

    private void tree() { launch(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), TREE); }

    private void launch(Intent intent, int code) {
        try { startActivityForResult(intent, code); }
        catch (ActivityNotFoundException e) { toast("Picker unavailable on this device."); }
    }

    @Override protected void onActivityResult(int code, int status, Intent data) {
        super.onActivityResult(code, status, data);
        if (status != RESULT_OK || data == null || data.getData() == null) return;
        if (code == PICK) inspect(data.getData());
        if (code == ZIP_PICK) restoreZip(data.getData());
        if (code == TREE) {
            try {
                int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION;
                if ((data.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0)
                    flags |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                library.resolver.takePersistableUriPermission(data.getData(), flags);
                refresh();
            } catch (SecurityException e) { toast("The provider didn’t allow persistent access."); }
        }
    }

    private void sources() {
        List<UriPermission> trees = library.trees();
        List<String> actions = new ArrayList<>(List.of("Choose media access", "Add a folder",
                "Refresh library", "Privacy and deletion limits", "How to use Image Cleaner",
                "Android app settings", "Unhide from ZIP"));
        for (UriPermission tree : trees) actions.add("Disconnect " + DocumentsContract.getTreeDocumentId(tree.getUri()));
        show(dialog("Access and settings").setItems(actions.toArray(new String[0]), (d, i) -> {
            switch (i) {
                case 0 -> access();
                case 1 -> tree();
                case 2 -> refresh();
                case 3 -> disclaimer();
                case 4 -> note("Finding files", "Tap one or more files, then choose DELETE or HIDE. Tap again to deselect. "
                        + "HIDE offers a password-protected ZIP or the device vault. Use Unhide from ZIP in Access and settings "
                        + "or select files in the vault and tap UNHIDE. Hold a library tile for file details. Pinch to zoom. "
                        + "Use Inspect or share a file here from another app. If the picker hides the path, "
                        + "look for matching bytes in your library.\n\nAdd folders to check unindexed files, including "
                        + "visible thumbnail folders. Some hidden folders and private caches cannot be opened. "
                        + "Folder access lasts until disconnected. Remote providers can use data.");
                case 5 -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                case 6 -> openZip();
                default -> {
                    UriPermission p = trees.get(i-7);
                    library.resolver.releasePersistableUriPermission(p.getUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | (p.isWritePermission() ? Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0));
                    refresh();
                }
            }
        }));
    }

    @Override protected void onStop() {
        if (scan != null) scan.cancel();
        grid.purge();
        super.onStop();
    }

    @Override protected void onDestroy() {
        grid.close();
        super.onDestroy();
    }
}
