package ever.green.warps.dialog;

import ever.green.warps.EvergreenWarpsPlugin;
import ever.green.warps.gui.WarpGuiHolder;
import ever.green.warps.manager.WarpManager;
import ever.green.warps.model.PlayerWarp;
import ever.green.warps.model.WarpCategory;
import ever.green.warps.model.WarpSort;
import ever.green.warps.util.TextUtil;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.action.DialogActionCallback;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Evergreen Paper 26.3 Dialogs for warp management, live description preview,
 * search, star ratings, category picking, passwords, bans, whitelists, sponsors, and confirmations.
 *
 * Follows Evergreen UI standards: #48ab76 primary, #7db597 sage accent, zero divider lines,
 * and working Back / Close buttons on every DialogAfterAction.NONE dialog.
 */
public class WarpDialogManager {

    private final EvergreenWarpsPlugin plugin;
    private final WarpManager warps;
    private final Set<UUID> openDialogViewers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Runnable> lastReturnAction = new ConcurrentHashMap<>();

    public WarpDialogManager(EvergreenWarpsPlugin plugin, WarpManager warps) {
        this.plugin = plugin;
        this.warps = warps;
    }

    public void handlePlayerQuit(UUID uuid) {
        if (uuid != null) {
            openDialogViewers.remove(uuid);
            lastReturnAction.remove(uuid);
        }
    }

    public void closeAllOpenDialogs() {
        for (UUID uuid : openDialogViewers) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                try { p.closeDialog(); } catch (Throwable ignored) {}
            }
        }
        openDialogViewers.clear();
        lastReturnAction.clear();
    }

    private void runReturn(Player p) {
        p.closeDialog();
        Runnable ret = lastReturnAction.remove(p.getUniqueId());
        if (ret != null) {
            ret.run();
        } else {
            plugin.getGuiManager().openHub(p);
        }
    }

    private DialogAction safeClick(DialogActionCallback callback, ClickCallback.Options options) {
        return DialogAction.customClick((res, aud) -> {
            if (!plugin.isEnabled()) {
                aud.closeDialog();
                return;
            }
            callback.accept(res, aud);
        }, options);
    }

    private ClickCallback.Options opts() {
        return ClickCallback.Options.builder()
                .uses(ClickCallback.UNLIMITED_USES)
                .lifetime(Duration.ofMinutes(20))
                .build();
    }

    private DialogBody headerIcon(ItemStack icon) {
        return DialogBody.item(icon != null && !icon.getType().isAir() ? icon : TextUtil.makeGlowingIcon(Material.COMPASS))
                .showDecorations(false)
                .showTooltip(false)
                .width(20)
                .height(20)
                .build();
    }

    private void addHeader(List<DialogBody> bodies, ItemStack icon, String text) {
        bodies.add(headerIcon(icon));
        bodies.add(DialogBody.plainMessage(TextUtil.color("&8• " + text + " &8•"), 320));
    }

    private static void sortLongestFirst(List<ActionButton> buttons) {
        if (buttons == null || buttons.size() <= 1) return;
        buttons.sort(java.util.Comparator.comparingInt((ActionButton b) -> pixelWidth(b.label())).reversed());
    }

    private static int pixelWidth(net.kyori.adventure.text.Component component) {
        if (component == null) return 0;
        String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(component);
        int w = 0;
        for (int i = 0; i < plain.length(); i++) {
            w += switch (plain.charAt(i)) {
                case 'i', '!', '.', ',', ':', ';', '|' -> 2;
                case '\'', 'l', '`' -> 3;
                case 'I', 't', ' ', '[', ']' -> 4;
                case '"', '*', '(', ')', '{', '}', '<', '>', 'f', 'k' -> 5;
                default -> 6;
            };
        }
        return w;
    }

    private ActionButton closeButton() {
        return ActionButton.builder(TextUtil.color("&#ffb3b3Close"))
                .tooltip(TextUtil.color("&#7db597Click here &fto close this menu."))
                .width(120)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, p::closeDialog);
                    } else {
                        aud.closeDialog();
                    }
                }, opts()))
                .build();
    }

    private void show(Player player, Dialog dialog, boolean silent) {
        if (!plugin.isEnabled()) return;
        openDialogViewers.add(player.getUniqueId());
        if (!silent && plugin.getHooks().shouldPlayMenuSound(player)) {
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.25f, 1.3f);
        }
        player.showDialog(dialog);
    }

    /**
     * Guards every Dialog button callback against stale warps deleted concurrently
     * (e.g., by an admin or from another window) so deleted warps can never be ghost-saved.
     */
    private boolean ensureWarpStillExists(Player player, PlayerWarp warp) {
        if (warps.getWarpById(warp.getId()).isPresent()) return true;
        player.closeDialog();
        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Warp &#7db597" + warp.getName() + " &fno longer exists."));
        return false;
    }

    // -------------------------------------------------------------------------
    // 1. Manage Warp Hub
    // -------------------------------------------------------------------------

    public void openManageWarp(Player player, PlayerWarp warp) {
        openManageWarp(player, warp, null, false);
    }

    public void openManageWarp(Player player, PlayerWarp warp, Runnable returnAction) {
        if (returnAction != null) {
            lastReturnAction.put(player.getUniqueId(), returnAction);
        }
        openManageWarp(player, warp, null, false);
    }

    public void openManageWarp(Player player, PlayerWarp warp, String status, boolean silent) {
        if (!ensureWarpStillExists(player, warp)) return;
        if (!warps.canManage(player, warp)) {
            player.closeDialog();
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "You don't have permission to manage &#7db597" + warp.getName() + "&f."));
            return;
        }

        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, warps.resolveBaseIcon(warp), "&#48ab76Manage Warp: &#7db597" + warp.getName());

        String ratingText = warp.getRatingCount() > 0
                ? String.format(Locale.US, "&e★ %.1f &7(%d)", warp.getAverageRating(), warp.getRatingCount())
                : "&7No ratings";
        String summary = "&7Category: &#7db597" + warp.getCategory().getDisplayName()
                + " &8• &7Monthly: &#7db597" + String.format(Locale.US, "%,d", warp.getMonthlyVisits())
                + " &8• &7Total: &f" + String.format(Locale.US, "%,d", warp.getVisits())
                + "\n&7Rating: " + ratingText
                + " &8• &7World: &f" + TextUtil.prettyWorld(warp.getWorld())
                + (warp.isSponsorActive() ? " &8• &e★ Sponsored (#" + warp.getSponsorSlot() + ")" : "");
        bodies.add(DialogBody.plainMessage(TextUtil.color(summary), 330));

        if (status != null && !status.isBlank()) {
            bodies.add(DialogBody.plainMessage(TextUtil.color(status), 330));
        }

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = new ArrayList<>();

        buttons.add(ActionButton.builder(TextUtil.color("&fEdit Description"))
                .tooltip(TextUtil.colorWithSprites("&#48ab76Warp Description\n&7Current: &f"
                        + (warp.getDescription() != null ? warp.getDescription() : "None")
                        + "\n\n&#7db597Click here &fto edit with live preview!"))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openDescriptionDialog(p, warp, warp.getDescription(), null));
                    }
                }, cb))
                .build());

        buttons.add(ActionButton.builder(TextUtil.color("&fChange Category"))
                .tooltip(TextUtil.color("&#48ab76Warp Category\n&7Current: &#7db597" + warp.getCategory().getDisplayName()
                        + "\n\n&#7db597Click here &fto choose a category!"))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openCategoryPicker(p, warp, true));
                    }
                }, cb))
                .build());

        buttons.add(ActionButton.builder(TextUtil.color("&fSet Icon (Held Item)"))
                .tooltip(TextUtil.color("&#48ab76Custom Warp Icon\n&7Uses the item in your main hand.\n\n&#7db597Click here &fto set!"))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!ensureWarpStillExists(p, warp)) return;
                            WarpManager.ActionResult r = warps.setIconFromItem(warp, p.getInventory().getItemInMainHand());
                            openManageWarp(p, warp, (r.ok() ? "&#48ab76✓ " : "&c✖ ") + r.message(), true);
                        });
                    }
                }, cb))
                .build());

        buttons.add(ActionButton.builder(TextUtil.color("&fCustom Icon Name"))
                .tooltip(TextUtil.color("&#48ab76Type Any Item Icon\n&7Set any Minecraft item or block name\n&7without needing to hold it!\n\n&#7db597Click here &fto type an item name."))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openCustomIconDialog(p, warp, null));
                    }
                }, cb))
                .build());

        buttons.add(ActionButton.builder(TextUtil.color("&#d4d4d4Reset Icon to Head"))
                .tooltip(TextUtil.color("&#48ab76Reset Warp Icon\n&7Resets the icon back to your player head.\n\n&#7db597Click here &fto reset."))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!ensureWarpStillExists(p, warp)) return;
                            warps.resetIcon(warp);
                            openManageWarp(p, warp, "&#48ab76✓ Reset warp icon to your player head.", true);
                        });
                    }
                }, cb))
                .build());

        buttons.add(ActionButton.builder(TextUtil.color("&fRelocate Here"))
                .tooltip(TextUtil.color("&#48ab76Relocate Warp\n&7Moves &f" + warp.getName() + " &7to where you are standing.\n\n&#7db597Click here &fto relocate!"))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!ensureWarpStillExists(p, warp)) return;
                            WarpManager.ActionResult r = warps.relocateWarp(p, warp);
                            openManageWarp(p, warp, (r.ok() ? "&#48ab76✓ " : "&c✖ ") + r.message(), true);
                        });
                    }
                }, cb))
                .build());

        buttons.add(ActionButton.builder(TextUtil.color("&fRename Warp"))
                .tooltip(TextUtil.color("&#48ab76Rename Warp\n&7Change the name of this warp.\n\n&#7db597Click here &fto rename!"))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!ensureWarpStillExists(p, warp)) return;
                            openRenameDialog(p, warp, null);
                        });
                    }
                }, cb))
                .build());

        String lockLabel = warp.isLocked() ? "&#ffb3b3✖ &fLocked: ON" : "&fLocked: &#d4d4d4OFF";
        buttons.add(ActionButton.builder(TextUtil.color(lockLabel))
                .tooltip(TextUtil.color("&#48ab76Warp Lock\n&7When locked, only you can teleport here.\n\n&#7db597Click here &fto toggle!"))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!ensureWarpStillExists(p, warp)) return;
                            warps.setLocked(warp, !warp.isLocked());
                            openManageWarp(p, warp, "&#48ab76✓ Warp is now " + (warp.isLocked() ? "&clocked" : "&#48ab76unlocked") + "&f.", true);
                        });
                    }
                }, cb))
                .build());

        String wlLabel = warp.isWhitelistEnabled() ? "&#98fbcb✔ &fWhitelist: ON" : "&fWhitelist: &#d4d4d4OFF";
        buttons.add(ActionButton.builder(TextUtil.color(wlLabel))
                .tooltip(TextUtil.color("&#48ab76Whitelist Mode\n&7When enabled, only whitelisted players can visit.\n\n&#7db597Click here &fto toggle!"))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!ensureWarpStillExists(p, warp)) return;
                            warps.setWhitelistEnabled(warp, !warp.isWhitelistEnabled());
                            openManageWarp(p, warp, "&#48ab76✓ Whitelist mode " + (warp.isWhitelistEnabled() ? "enabled" : "disabled") + ".", true);
                        });
                    }
                }, cb))
                .build());

        String pwLabel = warp.hasPassword() ? "&ePassword: Set" : "&fPassword: &#d4d4d4None";
        buttons.add(ActionButton.builder(TextUtil.color(pwLabel))
                .tooltip(TextUtil.color("&#48ab76Warp Password\n&7Require a password before players teleport.\n\n&#7db597Click here &fto set or clear!"))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openSetPasswordDialog(p, warp, null));
                    }
                }, cb))
                .build());

        String mapLabel = warp.isHiddenOnMap() ? "&fWeb Map Pin: &#d4d4d4OFF" : "&#98fbcb✔ &fWeb Map Pin: ON";
        buttons.add(ActionButton.builder(TextUtil.color(mapLabel))
                .tooltip(TextUtil.color("&#48ab76Web Map Visibility\n&7Controls whether this warp shows a pin on the live web map.\n&fCurrently: " + (warp.isHiddenOnMap() ? "&cHidden" : "&#48ab76Visible") + "\n\n&#7db597Click here &fto toggle!"))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!ensureWarpStillExists(p, warp)) return;
                            warps.setHiddenOnMap(warp, !warp.isHiddenOnMap());
                            openManageWarp(p, warp, "&#48ab76✓ Web map pin is now " + (warp.isHiddenOnMap() ? "&chidden" : "&#48ab76visible") + "&f.", true);
                        });
                    }
                }, cb))
                .build());

        if (plugin.getHooks().isShopFinderAvailable()) {
            boolean excluded = plugin.getHooks().isExcludedFromWtb(warp.getName());
            String wtbLabel = excluded ? "&fShow in /wtb: &#d4d4d4OFF" : "&#98fbcb✔ &fShow in /wtb: ON";
            buttons.add(ActionButton.builder(TextUtil.color(wtbLabel))
                    .tooltip(TextUtil.color("&#48ab76Shop Finder (/wtb)\n&7Controls whether nearby chest shops can link to this warp in &f/wtb&7.\n&fCurrently: " + (excluded ? "&cExcluded" : "&#48ab76Included") + "\n\n&#7db597Click here &fto toggle!"))
                    .width(154)
                    .action(safeClick((res, aud) -> {
                        if (aud instanceof Player p) {
                            Bukkit.getScheduler().runTask(plugin, () -> {
                                if (!ensureWarpStillExists(p, warp)) return;
                                boolean nowExcluded = !plugin.getHooks().isExcludedFromWtb(warp.getName());
                                plugin.getHooks().setExcludedFromWtb(warp.getName(), nowExcluded);
                                openManageWarp(p, warp, "&#48ab76✓ Warp is now " + (nowExcluded ? "&cexcluded from" : "&#48ab76included in") + " &f/wtb searches.", true);
                            });
                        }
                    }, cb))
                    .build());
        }

        buttons.add(ActionButton.builder(TextUtil.color("&fWarp Stats"))
                .tooltip(TextUtil.color("&#48ab76Warp Statistics\n&7View visits, favourites, rating breakdown,\n&7and sponsor status.\n\n&#7db597Click here &fto view stats!"))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openWarpStatsDialog(p, warp));
                    }
                }, cb))
                .build());

        if (plugin.getConfig().getBoolean("general.allow-warp-cost", false)) {
            buttons.add(ActionButton.builder(TextUtil.color("&fEntry Fee: &#b8f2d0" + (warp.getCost() > 0 ? plugin.getHooks().formatMoney(warp.getCost()) : "Free")))
                    .tooltip(TextUtil.color("&#48ab76Teleport Entry Fee\n&7Charge visitors a fee paid to you.\n\n&#7db597Click here &fto change!"))
                    .width(154)
                    .action(safeClick((res, aud) -> {
                        if (aud instanceof Player p) {
                            Bukkit.getScheduler().runTask(plugin, () -> openSetCostDialog(p, warp, null));
                        }
                    }, cb))
                    .build());
        }

        buttons.add(ActionButton.builder(TextUtil.color("&fManage Bans &#d4d4d4(" + warp.getBanned().size() + ")"))
                .tooltip(TextUtil.color("&#48ab76Warp Bans\n&7Banned players cannot visit or rate your warp.\n\n&#7db597Click here &fto manage bans!"))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openBansDialog(p, warp, null));
                    }
                }, cb))
                .build());

        buttons.add(ActionButton.builder(TextUtil.color("&fManage Whitelist &#d4d4d4(" + warp.getWhitelisted().size() + ")"))
                .tooltip(TextUtil.color("&#48ab76Warp Whitelist\n&7Add or remove players allowed while whitelist is ON.\n\n&#7db597Click here &fto manage whitelist!"))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openWhitelistDialog(p, warp, null));
                    }
                }, cb))
                .build());

        buttons.add(ActionButton.builder(TextUtil.color(warp.isSponsorActive() ? "&e★ Sponsored (#" + warp.getSponsorSlot() + ")" : "&fSponsor Warp"))
                .tooltip(TextUtil.color("&#48ab76Sponsor Warp\n&7Pin this warp at the top of &f/" + plugin.getBaseCommand() + "&7!\n\n&#7db597Click here &fto view sponsor slots!"))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openSponsorSlotsForWarp(p, warp, null));
                    }
                }, cb))
                .build());

        buttons.add(ActionButton.builder(TextUtil.color("&fTransfer Ownership"))
                .tooltip(TextUtil.color("&#48ab76Transfer Warp\n&7Give ownership of this warp to another player.\n\n&#7db597Click here &fto transfer."))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openTransferDialog(p, warp, null));
                    }
                }, cb))
                .build());

        sortLongestFirst(buttons);

        if (warp.isSponsorActive()) {
            buttons.add(ActionButton.builder(TextUtil.color("&#ffb3b3Remove Sponsor"))
                    .tooltip(TextUtil.color("&cRemove Sponsored Warp\n&7Removes &f" + warp.getName() + " &7from Sponsor Slot &#7db597#" + warp.getSponsorSlot() + "&7.\n&cNo refund will be given.\n\n&#7db597Click here &fto remove sponsor."))
                    .width(154)
                    .action(safeClick((res, aud) -> {
                        if (aud instanceof Player p) {
                            Bukkit.getScheduler().runTask(plugin, () -> openRemoveSponsorConfirm(p, warp, () -> openManageWarp(p, warp, null, true)));
                        }
                    }, cb))
                    .build());
        }

        buttons.add(ActionButton.builder(TextUtil.color("&#ffb3b3Delete Warp"))
                .tooltip(TextUtil.color("&cPermanently delete &f" + warp.getName() + "&c.\n\n&#7db597Click here &fto confirm."))
                .width(154)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openDeleteConfirm(p, warp));
                    }
                }, cb))
                .build());

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack to Warps"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to the warps menu."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> runReturn(p));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 2)));

        show(player, dialog, silent);
    }

    // -------------------------------------------------------------------------
    // 2. Edit Description (with Live Color Preview)
    // -------------------------------------------------------------------------

    public void openDescriptionDialog(Player player, PlayerWarp warp, String draft, String status) {
        if (!ensureWarpStillExists(player, warp)) return;
        int maxVisible = plugin.getConfig().getInt("general.max-description-length", 50);
        int curVisible = draft == null ? 0 : TextUtil.stripColors(draft).length();

        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.WRITABLE_BOOK), "&#48ab76Description: &#7db597" + warp.getName());
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&7Supports color codes (&a&l, &#48ab76hex&7), emojis & :sprites:. Max &f" + maxVisible
                        + " &7visible chars (&f" + curVisible + "/" + maxVisible + "&7). Leave blank to clear."), 320));

        if (draft != null && !draft.isBlank()) {
            bodies.add(DialogBody.plainMessage(TextUtil.colorWithSprites("&7Preview: &f" + draft), 320));
        }
        if (status != null) {
            bodies.add(DialogBody.plainMessage(TextUtil.color(status), 320));
        }

        // Allow generous raw length (240) so hex codes like &#48ab76 don't consume the visible limit
        TextDialogInput input = DialogInput.text("desc", TextUtil.color("&#48ab76Warp Description"))
                .width(300)
                .maxLength(240)
                .initial(draft != null ? draft : "")
                .build();

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = List.of(
                ActionButton.builder(TextUtil.color("&#98fbcb✔ &fSave Description"))
                        .tooltip(TextUtil.color("&#7db597Click here &fto save!"))
                        .width(150)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                String val = res.getText("desc");
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!ensureWarpStillExists(p, warp)) return;
                                    WarpManager.ActionResult r = warps.updateDescription(warp, val);
                                    if (r.ok()) openManageWarp(p, warp, "&#48ab76✓ " + r.message(), true);
                                    else openDescriptionDialog(p, warp, val, "&c✖ " + r.message());
                                });
                            }
                        }, cb))
                        .build(),
                ActionButton.builder(TextUtil.color("&fLive Preview"))
                        .tooltip(TextUtil.color("&#7db597Click here &fto preview colors before saving."))
                        .width(150)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                String val = res.getText("desc");
                                Bukkit.getScheduler().runTask(plugin, () -> openDescriptionDialog(p, warp, val, null));
                            }
                        }, cb))
                        .build(),
                ActionButton.builder(TextUtil.color("&#d4d4d4Clear Description"))
                        .tooltip(TextUtil.color("&#7db597Click here &fto remove the description."))
                        .width(150)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!ensureWarpStillExists(p, warp)) return;
                                    warps.setDescription(warp, null);
                                    openManageWarp(p, warp, "&#48ab76✓ Cleared description.", true);
                                });
                            }
                        }, cb))
                        .build()
        );

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to Manage Warp."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openManageWarp(p, warp, null, true));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(input))
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 2)));

        show(player, dialog, false);
    }

    // -------------------------------------------------------------------------
    // 3. Category Picker (/categorizewarp & Manage Warp)
    // -------------------------------------------------------------------------

    public void openCategoryPicker(Player player, PlayerWarp warp, boolean returnToManage) {
        if (!ensureWarpStillExists(player, warp)) return;
        if (!warps.canManage(player, warp)) {
            player.closeDialog();
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "You don't own &#7db597" + warp.getName() + "&f."));
            return;
        }

        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.COMPASS), "&#48ab76Categorize Warp: &#7db597" + warp.getName());
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&fChoose which category &#7db597" + warp.getName() + " &fbelongs in."), 310));

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = new ArrayList<>();
        for (WarpCategory cat : WarpCategory.values()) {
            boolean current = warp.getCategory() == cat;
            String label = (current ? "&#98fbcb✔ &f" : "&f") + cat.getDisplayName();
            buttons.add(ActionButton.builder(TextUtil.color(label))
                    .tooltip(TextUtil.color("&#48ab76" + cat.getDisplayName() + "\n&7" + cat.getDescription()
                            + (current ? "\n\n&#48ab76Currently selected" : "\n\n&#7db597Click here &fto assign.")))
                    .width(154)
                    .action(safeClick((res, aud) -> {
                        if (aud instanceof Player p) {
                            Bukkit.getScheduler().runTask(plugin, () -> {
                                if (!ensureWarpStillExists(p, warp)) return;
                                warps.setCategory(warp, cat);
                                if (returnToManage) {
                                    openManageWarp(p, warp, "&#48ab76✓ Category set to &#7db597" + cat.getDisplayName() + "&f.", true);
                                } else {
                                    p.closeDialog();
                                    p.sendMessage(TextUtil.color(TextUtil.PREFIX + "Set &#48ab76" + warp.getName()
                                            + "&f's category to &#7db597" + cat.getDisplayName() + "&f!"));
                                }
                            });
                        }
                    }, cb))
                    .build());
        }

        sortLongestFirst(buttons);

        ActionButton exitBtn = returnToManage
                ? ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack to Manage"))
                        .tooltip(TextUtil.color("&#7db597Click here &fto return to Manage Warp."))
                        .width(160)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                Bukkit.getScheduler().runTask(plugin, () -> openManageWarp(p, warp, null, true));
                            }
                        }, cb))
                        .build()
                : closeButton();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .build())
                .type(DialogType.multiAction(buttons, exitBtn, 2)));

        show(player, dialog, false);
    }

    // -------------------------------------------------------------------------
    // 4. Search Warps
    // -------------------------------------------------------------------------

    public void openSearchDialog(Player player, WarpCategory scopedCategory) {
        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.OAK_SIGN), "&#48ab76Search Player Warps");
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&7Search by warp name, owner, description, or category (handles typos!)."), 310));

        TextDialogInput input = DialogInput.text("query", TextUtil.color("&#48ab76Search Term"))
                .width(280)
                .maxLength(40)
                .initial("")
                .build();

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = List.of(
                ActionButton.builder(TextUtil.color("&fSearch"))
                        .tooltip(TextUtil.color("&#7db597Click here &fto filter matching warps!"))
                        .width(180)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                String q = res.getText("query");
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    p.closeDialog();
                                    if (q == null || q.isBlank()) {
                                        plugin.getGuiManager().openBrowser(p,
                                                scopedCategory != null ? WarpGuiHolder.Screen.CATEGORY : WarpGuiHolder.Screen.ALL,
                                                scopedCategory, warps.getPlayerSort(p.getUniqueId()), null, 0);
                                    } else {
                                        plugin.getGuiManager().openBrowser(p, WarpGuiHolder.Screen.SEARCH,
                                                scopedCategory, warps.getPlayerSort(p.getUniqueId()), q.trim(), 0);
                                    }
                                });
                            }
                        }, cb))
                        .build()
        );

        sortLongestFirst(buttons);

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack to Warps"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to the warps menu."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            p.closeDialog();
                            plugin.getGuiManager().openHub(p);
                        });
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(input))
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 1)));

        show(player, dialog, false);
    }

    // -------------------------------------------------------------------------
    // 5. Rate Warp (1-5 Stars, Blocks Banned Players)
    // -------------------------------------------------------------------------

    public void openRateWarp(Player player, PlayerWarp warp) {
        openRateWarp(player, warp, null, false);
    }

    public void openRateWarp(Player player, PlayerWarp warp, Runnable returnAction) {
        if (returnAction != null) {
            lastReturnAction.put(player.getUniqueId(), returnAction);
        }
        openRateWarp(player, warp, null, false);
    }

    public void openRateWarp(Player player, PlayerWarp warp, String status, boolean silent) {
        if (!ensureWarpStillExists(player, warp)) return;
        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, warps.resolveBaseIcon(warp), "&#48ab76Rate Warp: &#7db597" + warp.getName());

        Integer myRating = warp.getRatings().get(player.getUniqueId());
        String avg = warp.getRatingCount() > 0
                ? String.format(Locale.US, "&e★ %.1f &7(%d ratings)", warp.getAverageRating(), warp.getRatingCount())
                : "&7No ratings yet";
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&7Owner: &f" + warp.getOwnerName() + " &8• &7Average: " + avg
                        + " &8• &7Favourites: &f" + String.format(Locale.US, "%,d", warp.getFavouriteCount())
                        + (myRating != null ? "\n&7Your rating: &e" + "★".repeat(myRating) : "")), 320));

        String cannotRateReason = null;
        if (warp.isOwner(player.getUniqueId())) {
            cannotRateReason = "&7You cannot rate your own warp.";
        } else if (plugin.getConfig().getBoolean("general.block-altaccount-rating", true)
                && player.hasPermission("altaccount") && !warps.hasAdminBypass(player)) {
            cannotRateReason = "&cAlt accounts are not allowed to rate warps.";
        } else if (plugin.getConfig().getBoolean("general.block-banned-from-rating", true)
                && warp.isBanned(player.getUniqueId()) && !warps.hasAdminBypass(player)) {
            cannotRateReason = "&cYou cannot rate a warp you are banned from.";
        }
        if (cannotRateReason != null && status == null) {
            bodies.add(DialogBody.plainMessage(TextUtil.color(cannotRateReason), 320));
        }

        if (status != null) {
            bodies.add(DialogBody.plainMessage(TextUtil.color(status), 320));
        }

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = new ArrayList<>();

        if (cannotRateReason == null) {
            for (int s = 1; s <= 5; s++) {
                final int stars = s;
                String starStr = "&e" + "★".repeat(stars) + "&8" + "★".repeat(5 - stars);
                buttons.add(ActionButton.builder(TextUtil.color(starStr + " &f(" + stars + ")"))
                        .tooltip(TextUtil.color("&#7db597Click here &fto rate &f" + warp.getName() + " &e" + stars + " ★&f!"))
                        .width(150)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!ensureWarpStillExists(p, warp)) return;
                                    WarpManager.ActionResult r = warps.rateWarp(p, warp, stars);
                                    openRateWarp(p, warp, (r.ok() ? "&#48ab76✓ " : "&c✖ ") + r.message(), true);
                                });
                            }
                        }, cb))
                        .build());
            }
        }

        boolean isFav = warp.isFavouritedBy(player.getUniqueId());
        buttons.add(ActionButton.builder(TextUtil.color(isFav ? "&e★ Favourited" : "&fAdd to Favourites"))
                .tooltip(TextUtil.color("&#7db597Click here &fto " + (isFav ? "remove from" : "add to") + " favourites."))
                .width(150)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!ensureWarpStillExists(p, warp)) return;
                            boolean added = warps.toggleFavourite(p, warp);
                            openRateWarp(p, warp, added ? "&#48ab76✓ Added to favourites!" : "&7Removed from favourites.", true);
                        });
                    }
                }, cb))
                .build());

        if (myRating != null) {
            buttons.add(ActionButton.builder(TextUtil.color("&#d4d4d4Remove My Rating"))
                    .tooltip(TextUtil.color("&#7db597Click here &fto clear your rating."))
                    .width(150)
                    .action(safeClick((res, aud) -> {
                        if (aud instanceof Player p) {
                            Bukkit.getScheduler().runTask(plugin, () -> {
                                if (!ensureWarpStillExists(p, warp)) return;
                                warps.removeRating(p, warp);
                                openRateWarp(p, warp, "&7Removed your rating.", true);
                            });
                        }
                    }, cb))
                    .build());
        }

        long ownerPublicWarps = warps.getWarpsByOwner(warp.getOwnerUuid()).stream()
                .filter(w -> !w.isLocked()).count();
        if (ownerPublicWarps >= 2) {
            buttons.add(ActionButton.builder(TextUtil.color("&fMore by " + warp.getOwnerName() + " &#d4d4d4(" + ownerPublicWarps + ")"))
                    .tooltip(TextUtil.color("&#48ab76" + warp.getOwnerName() + "'s Warps\n&7Browse all " + ownerPublicWarps + " public warps owned by &f" + warp.getOwnerName() + "&7.\n\n&#7db597Click here &fto browse!"))
                    .width(150)
                    .action(safeClick((res, aud) -> {
                        if (aud instanceof Player p) {
                            Bukkit.getScheduler().runTask(plugin, () -> {
                                p.closeDialog();
                                plugin.getGuiManager().openPlayerWarps(p, warp.getOwnerUuid(), warp.getOwnerName(),
                                        warps.getPlayerSort(p.getUniqueId()), 0);
                            });
                        }
                    }, cb))
                    .build());
        }

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack to Warps"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to the warps menu."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> runReturn(p));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 2)));

        show(player, dialog, silent);
    }

    // -------------------------------------------------------------------------
    // 6. Password Prompt (Visitor) & Set Password (Owner)
    // -------------------------------------------------------------------------

    public void openPasswordPrompt(Player player, PlayerWarp warp) {
        openPasswordPrompt(player, warp, null);
    }

    public void openPasswordPrompt(Player player, PlayerWarp warp, String status) {
        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.TRIPWIRE_HOOK), "&#48ab76Password Required: &#7db597" + warp.getName());
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&fEnter the password for &#7db597" + warp.getName() + " &fto teleport."), 300));
        if (status != null) {
            bodies.add(DialogBody.plainMessage(TextUtil.color(status), 300));
        }

        TextDialogInput input = DialogInput.text("password", TextUtil.color("&#48ab76Warp Password"))
                .width(260)
                .maxLength(40)
                .initial("")
                .build();

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = List.of(
                ActionButton.builder(TextUtil.color("&#98fbcb✔ &fUnlock & Teleport"))
                        .tooltip(TextUtil.color("&#7db597Click here &fto enter password and teleport!"))
                        .width(180)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                String pw = res.getText("password");
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (pw == null || !pw.equals(warp.getPassword())) {
                                        openPasswordPrompt(p, warp, "&c✖ Incorrect password, please try again.");
                                        return;
                                    }
                                    p.closeDialog();
                                    warps.teleportPlayer(p, warp, pw);
                                });
                            }
                        }, cb))
                        .build()
        );

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack to Warps"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to the warps menu."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> runReturn(p));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(input))
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 1)));

        show(player, dialog, false);
    }

    public void openSetPasswordDialog(Player player, PlayerWarp warp, String status) {
        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.TRIPWIRE_HOOK), "&#48ab76Set Password: &#7db597" + warp.getName());
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                warp.hasPassword()
                        ? "&7This warp currently has a password set."
                        : "&7No password is set — anyone can visit."), 310));
        if (status != null) bodies.add(DialogBody.plainMessage(TextUtil.color(status), 310));

        TextDialogInput input = DialogInput.text("password", TextUtil.color("&#48ab76New Password"))
                .width(260)
                .maxLength(plugin.getConfig().getInt("general.max-password-length", 15))
                .initial(warp.hasPassword() ? warp.getPassword() : "")
                .build();

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = List.of(
                ActionButton.builder(TextUtil.color("&#98fbcb✔ &fSave Password"))
                        .width(150)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                String pw = res.getText("password");
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!ensureWarpStillExists(p, warp)) return;
                                    warps.setPassword(warp, pw);
                                    openManageWarp(p, warp, warp.hasPassword()
                                            ? "&#48ab76✓ Warp password updated!"
                                            : "&#48ab76✓ Warp password cleared.", true);
                                });
                            }
                        }, cb))
                        .build(),
                ActionButton.builder(TextUtil.color("&#d4d4d4Remove Password"))
                        .width(150)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!ensureWarpStillExists(p, warp)) return;
                                    warps.setPassword(warp, null);
                                    openManageWarp(p, warp, "&#48ab76✓ Warp password removed.", true);
                                });
                            }
                        }, cb))
                        .build()
        );

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to Manage Warp."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openManageWarp(p, warp, null, true));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(input))
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 2)));

        show(player, dialog, false);
    }

    // -------------------------------------------------------------------------
    // 7. Entry Fee, Rename, Transfer
    // -------------------------------------------------------------------------

    public void openSetCostDialog(Player player, PlayerWarp warp, String status) {
        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.GOLD_INGOT), "&#48ab76Entry Fee: &#7db597" + warp.getName());
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&7Set a teleport fee paid directly to you when players visit (0 = Free)."), 310));
        if (status != null) bodies.add(DialogBody.plainMessage(TextUtil.color(status), 310));

        TextDialogInput input = DialogInput.text("cost", TextUtil.color("&#48ab76Fee Amount"))
                .width(240)
                .maxLength(12)
                .initial(warp.getCost() > 0 ? String.valueOf((long) warp.getCost()) : "0")
                .build();

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = List.of(
                ActionButton.builder(TextUtil.color("&#98fbcb✔ &fSave Fee"))
                        .width(150)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                String raw = res.getText("cost");
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    try {
                                        double val = Double.parseDouble(raw == null ? "0" : raw.trim());
                                        if (val < 0 || val > 10_000_000) {
                                            openSetCostDialog(p, warp, "&cEnter a number between 0 and 10,000,000.");
                                            return;
                                        }
                                        warps.setCost(warp, val);
                                        openManageWarp(p, warp, "&#48ab76✓ Entry fee set to &#7db597"
                                                + (val > 0 ? plugin.getHooks().formatMoney(val) : "Free") + "&f.", true);
                                    } catch (NumberFormatException e) {
                                        openSetCostDialog(p, warp, "&cPlease enter a valid number.");
                                    }
                                });
                            }
                        }, cb))
                        .build(),
                ActionButton.builder(TextUtil.color("&#d4d4d4Set Free ($0)"))
                        .width(150)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    warps.setCost(warp, 0.0);
                                    openManageWarp(p, warp, "&#48ab76✓ Warp is now free to visit.", true);
                                });
                            }
                        }, cb))
                        .build()
        );

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to Manage Warp."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openManageWarp(p, warp, null, true));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(input))
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 2)));

        show(player, dialog, false);
    }

    public void openCustomIconDialog(Player player, PlayerWarp warp, String status) {
        if (!ensureWarpStillExists(player, warp)) return;
        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, warps.resolveBaseIcon(warp), "&#48ab76Custom Icon: &#7db597" + warp.getName());
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&fType any Minecraft item or block name below.\n&7Examples: &#7db597cherry_sapling&7, &#7db597lantern&7, &#7db597beacon&7, &#7db597moss_block"), 320));
        if (status != null) {
            bodies.add(DialogBody.plainMessage(TextUtil.color(status), 320));
        }

        TextDialogInput input = DialogInput.text("icon_name", TextUtil.color("&#48ab76Item or Block Name"))
                .width(280)
                .maxLength(48)
                .initial(warp.getIconMaterial() != null ? warp.getIconMaterial().toLowerCase(Locale.ROOT) : "")
                .build();

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = List.of(
                ActionButton.builder(TextUtil.color("&#98fbcb✔ &fSet Icon"))
                        .tooltip(TextUtil.color("&#7db597Click here &fto apply this icon."))
                        .width(180)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                String raw = res.getText("icon_name");
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!ensureWarpStillExists(p, warp)) return;
                                    if (raw == null || raw.isBlank()) {
                                        openCustomIconDialog(p, warp, "&cPlease enter a valid Minecraft item name.");
                                        return;
                                    }
                                    String norm = raw.trim().toUpperCase(Locale.ROOT).replace(' ', '_');
                                    if (norm.startsWith("MINECRAFT:")) {
                                        norm = norm.substring("MINECRAFT:".length());
                                    }
                                    Material mat = Material.matchMaterial(norm);
                                    if (mat == null || mat.isAir() || !mat.isItem()) {
                                        openCustomIconDialog(p, warp, "&cUnknown or unobtainable item: &f" + raw.trim());
                                        return;
                                    }
                                    WarpManager.ActionResult r = warps.setIconFromMaterial(warp, mat);
                                    openManageWarp(p, warp, (r.ok() ? "&#48ab76✓ " : "&c✖ ") + r.message(), true);
                                });
                            }
                        }, cb))
                        .build()
        );

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to Manage Warp."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openManageWarp(p, warp, null, true));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(input))
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 1)));

        show(player, dialog, status != null);
    }

    public void openRenameDialog(Player player, PlayerWarp warp, String status) {
        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.NAME_TAG), "&#48ab76Rename Warp: &#7db597" + warp.getName());
        if (status != null) bodies.add(DialogBody.plainMessage(TextUtil.color(status), 310));

        TextDialogInput input = DialogInput.text("new_name", TextUtil.color("&#48ab76New Warp Name"))
                .width(260)
                .maxLength(plugin.getConfig().getInt("general.max-name-length", 24))
                .initial(warp.getName())
                .build();

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = List.of(
                ActionButton.builder(TextUtil.color("&#98fbcb✔ &fRename"))
                        .width(180)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                String val = res.getText("new_name");
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!ensureWarpStillExists(p, warp)) return;
                                    WarpManager.ActionResult r = warps.renameWarp(p, warp, val);
                                    if (r.ok()) openManageWarp(p, warp, "&#48ab76✓ " + r.message(), true);
                                    else openRenameDialog(p, warp, "&c✖ " + r.message());
                                });
                            }
                        }, cb))
                        .build()
        );

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to Manage Warp."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openManageWarp(p, warp, null, true));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(input))
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 1)));

        show(player, dialog, false);
    }

    public void openTransferDialog(Player player, PlayerWarp warp, String status) {
        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.PLAYER_HEAD), "&#48ab76Transfer Warp: &#7db597" + warp.getName());
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&7Enter the username of the player who will become the new owner."), 310));
        if (status != null) bodies.add(DialogBody.plainMessage(TextUtil.color(status), 310));

        TextDialogInput input = DialogInput.text("target", TextUtil.color("&#48ab76New Owner Username"))
                .width(260)
                .maxLength(20)
                .initial("")
                .build();

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = List.of(
                ActionButton.builder(TextUtil.color("&#98fbcb✔ &fTransfer Ownership"))
                        .width(180)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                String name = res.getText("target");
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!ensureWarpStillExists(p, warp)) return;
                                    if (name == null || name.isBlank()) {
                                        openTransferDialog(p, warp, "&cEnter a player username.");
                                        return;
                                    }
                                    OfflinePlayer target = warps.resolveCachedPlayer(name).orElse(null);
                                    if (target == null) {
                                        openTransferDialog(p, warp, "&c✖ Player '" + name.trim() + "' has never joined Evergreen.");
                                        return;
                                    }
                                    WarpManager.ActionResult r = warps.transferWarp(p, warp, target);
                                    if (r.ok()) {
                                        p.closeDialog();
                                        p.sendMessage(TextUtil.color(TextUtil.PREFIX + r.message()));
                                    } else {
                                        openTransferDialog(p, warp, "&c✖ " + r.message());
                                    }
                                });
                            }
                        }, cb))
                        .build()
        );

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to Manage Warp."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openManageWarp(p, warp, null, true));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(input))
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 1)));

        show(player, dialog, false);
    }

    // -------------------------------------------------------------------------
    // 8. Manage Bans & Manage Whitelist
    // -------------------------------------------------------------------------

    public void openBansDialog(Player player, PlayerWarp warp, String status) {
        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.IRON_BARS), "&#48ab76Bans: &#7db597" + warp.getName());
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&7Banned players cannot visit or rate your warp. Click a player below to unban them."), 320));
        if (status != null) bodies.add(DialogBody.plainMessage(TextUtil.color(status), 320));

        TextDialogInput input = DialogInput.text("target", TextUtil.color("&#48ab76Player Username"))
                .width(260)
                .maxLength(20)
                .initial("")
                .build();

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = new ArrayList<>();

        buttons.add(ActionButton.builder(TextUtil.color("&#ffb3b3Ban Player"))
                .width(150)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        String name = res.getText("target");
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!ensureWarpStillExists(p, warp)) return;
                            if (name == null || name.isBlank()) {
                                openBansDialog(p, warp, "&cEnter a username to ban.");
                                return;
                            }
                            OfflinePlayer target = warps.resolveCachedPlayer(name).orElse(null);
                            if (target == null) {
                                openBansDialog(p, warp, "&c✖ Player '" + name.trim() + "' was not found.");
                                return;
                            }
                            WarpManager.ActionResult r = warps.banPlayer(warp, target, null);
                            openBansDialog(p, warp, (r.ok() ? "&#48ab76✓ " : "&c✖ ") + r.message());
                        });
                    }
                }, cb))
                .build());

        buttons.add(ActionButton.builder(TextUtil.color("&fUnban Player"))
                .width(150)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        String name = res.getText("target");
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!ensureWarpStillExists(p, warp)) return;
                            if (name == null || name.isBlank()) {
                                openBansDialog(p, warp, "&cEnter a username to unban.");
                                return;
                            }
                            OfflinePlayer target = warps.resolveCachedPlayer(name).orElse(null);
                            if (target == null) {
                                openBansDialog(p, warp, "&c✖ Player '" + name.trim() + "' was not found.");
                                return;
                            }
                            WarpManager.ActionResult r = warps.unbanPlayer(warp, target);
                            openBansDialog(p, warp, (r.ok() ? "&#48ab76✓ " : "&c✖ ") + r.message());
                        });
                    }
                }, cb))
                .build());

        int shown = 0;
        for (UUID bannedUuid : warp.getBanned()) {
            if (shown++ >= 8) break;
            OfflinePlayer op = Bukkit.getOfflinePlayer(bannedUuid);
            String label = op.getName() != null ? op.getName() : bannedUuid.toString().substring(0, 8);
            buttons.add(ActionButton.builder(TextUtil.color("&#ffb3b3✖ &f" + label))
                    .tooltip(TextUtil.color("&#7db597Click here &fto unban &f" + label + "&f."))
                    .width(150)
                    .action(safeClick((res, aud) -> {
                        if (aud instanceof Player p) {
                            Bukkit.getScheduler().runTask(plugin, () -> {
                                WarpManager.ActionResult r = warps.unbanPlayer(warp, op);
                                openBansDialog(p, warp, "&#48ab76✓ " + r.message());
                            });
                        }
                    }, cb))
                    .build());
        }

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to Manage Warp."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openManageWarp(p, warp, null, true));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(input))
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 2)));

        show(player, dialog, false);
    }

    public void openWhitelistDialog(Player player, PlayerWarp warp, String status) {
        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.PAPER), "&#48ab76Whitelist: &#7db597" + warp.getName());
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&7Whitelist mode is currently " + (warp.isWhitelistEnabled() ? "&#48ab76ON" : "&7OFF")
                        + "&7. Click a player below to remove them."), 320));
        if (status != null) bodies.add(DialogBody.plainMessage(TextUtil.color(status), 320));

        TextDialogInput input = DialogInput.text("target", TextUtil.color("&#48ab76Player Username"))
                .width(260)
                .maxLength(20)
                .initial("")
                .build();

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = new ArrayList<>();

        buttons.add(ActionButton.builder(TextUtil.color("&#98fbcb+ &fAdd Player"))
                .width(150)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        String name = res.getText("target");
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!ensureWarpStillExists(p, warp)) return;
                            if (name == null || name.isBlank()) {
                                openWhitelistDialog(p, warp, "&cEnter a username to whitelist.");
                                return;
                            }
                            OfflinePlayer target = warps.resolveCachedPlayer(name).orElse(null);
                            if (target == null) {
                                openWhitelistDialog(p, warp, "&c✖ Player '" + name.trim() + "' was not found.");
                                return;
                            }
                            WarpManager.ActionResult r = warps.addWhitelist(warp, target);
                            openWhitelistDialog(p, warp, "&#48ab76✓ " + r.message());
                        });
                    }
                }, cb))
                .build());

        buttons.add(ActionButton.builder(TextUtil.color("&#ffb3b3Remove Player"))
                .width(150)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        String name = res.getText("target");
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!ensureWarpStillExists(p, warp)) return;
                            if (name == null || name.isBlank()) {
                                openWhitelistDialog(p, warp, "&cEnter a username to remove.");
                                return;
                            }
                            OfflinePlayer target = warps.resolveCachedPlayer(name).orElse(null);
                            if (target == null) {
                                openWhitelistDialog(p, warp, "&c✖ Player '" + name.trim() + "' was not found.");
                                return;
                            }
                            WarpManager.ActionResult r = warps.removeWhitelist(warp, target);
                            openWhitelistDialog(p, warp, "&#48ab76✓ " + r.message());
                        });
                    }
                }, cb))
                .build());

        int shown = 0;
        for (UUID wlUuid : warp.getWhitelisted()) {
            if (shown++ >= 8) break;
            OfflinePlayer op = Bukkit.getOfflinePlayer(wlUuid);
            String label = op.getName() != null ? op.getName() : wlUuid.toString().substring(0, 8);
            buttons.add(ActionButton.builder(TextUtil.color("&#ffb3b3✖ &f" + label))
                    .tooltip(TextUtil.color("&#7db597Click here &fto remove &f" + label + " &ffrom the whitelist."))
                    .width(150)
                    .action(safeClick((res, aud) -> {
                        if (aud instanceof Player p) {
                            Bukkit.getScheduler().runTask(plugin, () -> {
                                WarpManager.ActionResult r = warps.removeWhitelist(warp, op);
                                openWhitelistDialog(p, warp, "&#48ab76✓ " + r.message());
                            });
                        }
                    }, cb))
                    .build());
        }

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to Manage Warp."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openManageWarp(p, warp, null, true));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(input))
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 2)));

        show(player, dialog, false);
    }

    // -------------------------------------------------------------------------
    // 9. Sponsor Picker & Purchase Confirm
    // -------------------------------------------------------------------------

    public void openSponsorPicker(Player player, int sponsorSlot) {
        List<PlayerWarp> owned = warps.getWarpsByOwner(player.getUniqueId());
        WarpManager.SponsorSlotConfig cfg = warps.getSponsorSlotConfigs().get(sponsorSlot);
        if (cfg == null) return;

        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.EMERALD), "&#48ab76Sponsor Slot #" + sponsorSlot);
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&7Price: &#48ab76" + plugin.getHooks().formatMoney(cfg.price())
                        + " &8• &7Duration: &#7db597" + TextUtil.formatDuration(cfg.durationSeconds())
                        + (owned.isEmpty()
                        ? "\n&cYou don't own any warps yet! Create one with /" + plugin.getBaseCommand() + " set <name>."
                        : "\n&fPick which of your warps to feature in this slot:")), 320));

        TextDialogInput msgInput = DialogInput.text("sponsor_msg", TextUtil.color("&#7db597Optional Sponsor Message"))
                .width(290)
                .maxLength(plugin.getConfig().getInt("general.max-sponsor-message-length", 100))
                .initial("")
                .build();

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = new ArrayList<>();
        for (PlayerWarp w : owned) {
            buttons.add(ActionButton.builder(TextUtil.color("&e★ &f" + w.getName()))
                    .tooltip(TextUtil.color("&#48ab76Sponsor " + w.getName()
                            + "\n&7Price: &#48ab76" + plugin.getHooks().formatMoney(cfg.price())
                            + "\n&7Duration: &#7db597" + TextUtil.formatDuration(cfg.durationSeconds())
                            + "\n\n&#7db597Click here &fto sponsor this warp!"))
                    .width(152)
                    .action(safeClick((res, aud) -> {
                        if (aud instanceof Player p) {
                            String msg = res.getText("sponsor_msg");
                            Bukkit.getScheduler().runTask(plugin, () -> {
                                WarpManager.ActionResult r = warps.purchaseSponsor(p, w, sponsorSlot, msg);
                                p.closeDialog();
                                p.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                            });
                        }
                    }, cb))
                    .build());
        }

        sortLongestFirst(buttons);

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack to Warps"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to the warps menu."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            p.closeDialog();
                            plugin.getGuiManager().openHub(p);
                        });
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(owned.isEmpty() ? List.of() : List.of(msgInput))
                        .build())
                .type(buttons.isEmpty() ? DialogType.notice(backBtn) : DialogType.multiAction(buttons, backBtn, 2)));

        show(player, dialog, false);
    }

    public void openSponsorSlotsForWarp(Player player, PlayerWarp warp, String status) {
        Map<Integer, PlayerWarp> active = warps.getActiveSponsors();
        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.EMERALD), "&#48ab76Sponsor: &#7db597" + warp.getName());
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&7Choose an open sponsor slot below to feature &f" + warp.getName() + " &7at the top of &f/" + plugin.getBaseCommand() + "&7."), 320));
        if (status != null) bodies.add(DialogBody.plainMessage(TextUtil.color(status), 320));

        TextDialogInput msgInput = DialogInput.text("sponsor_msg", TextUtil.color("&#7db597Optional Sponsor Message"))
                .width(290)
                .maxLength(plugin.getConfig().getInt("general.max-sponsor-message-length", 100))
                .initial(warp.getSponsorMessage() != null ? warp.getSponsorMessage() : "")
                .build();

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = new ArrayList<>();
        for (WarpManager.SponsorSlotConfig cfg : warps.getSponsorSlotConfigs().values()) {
            PlayerWarp occ = active.get(cfg.slot());
            if (occ != null) {
                long rem = Math.max(0L, (occ.getSponsorExpiresAt() - System.currentTimeMillis()) / 1000L);
                boolean canRemove = occ.isOwner(player.getUniqueId()) || warps.isSponsorAdmin(player) || warps.hasAdminBypass(player);
                buttons.add(ActionButton.builder(TextUtil.color((canRemove ? "&#ffb3b3✖ &f" : "&#d4d4d4") + "Slot #" + cfg.slot() + " (" + occ.getName() + ")"))
                        .tooltip(TextUtil.color("&7Occupied by &#7db597" + occ.getName()
                                + "\n&7Ends in &f" + TextUtil.formatDuration(rem)
                                + (canRemove ? "\n\n&cClick here &fto remove sponsor (no refund)." : "")))
                        .width(152)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!ensureWarpStillExists(p, warp)) return;
                                    if (occ.isOwner(p.getUniqueId()) || warps.isSponsorAdmin(p) || warps.hasAdminBypass(p)) {
                                        openRemoveSponsorConfirm(p, occ, () -> openSponsorSlotsForWarp(p, warp, null));
                                    } else {
                                        openSponsorSlotsForWarp(p, warp, "&7Slot #" + cfg.slot() + " is occupied by &#7db597" + occ.getName() + " &7for " + TextUtil.formatDuration(rem) + ".");
                                    }
                                });
                            }
                        }, cb))
                        .build());
            } else {
                buttons.add(ActionButton.builder(TextUtil.color("&fSlot #" + cfg.slot() + " &#b8f2d0• &f" + plugin.getHooks().formatMoney(cfg.price())))
                        .tooltip(TextUtil.color("&#48ab76Open Sponsor Slot #" + cfg.slot()
                                + "\n&7Price: &#48ab76" + plugin.getHooks().formatMoney(cfg.price())
                                + "\n&7Duration: &#7db597" + TextUtil.formatDuration(cfg.durationSeconds())
                                + "\n\n&#7db597Click here &fto sponsor!"))
                        .width(152)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                String msg = res.getText("sponsor_msg");
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!ensureWarpStillExists(p, warp)) return;
                                    WarpManager.ActionResult r = warps.purchaseSponsor(p, warp, cfg.slot(), msg);
                                    if (r.ok()) openManageWarp(p, warp, "&#48ab76✓ " + r.message(), true);
                                    else openSponsorSlotsForWarp(p, warp, "&c✖ " + r.message());
                                });
                            }
                        }, cb))
                        .build());
            }
        }

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to Manage Warp."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openManageWarp(p, warp, null, true));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(msgInput))
                        .build())
                .type(buttons.isEmpty() ? DialogType.notice(backBtn) : DialogType.multiAction(buttons, backBtn, 2)));

        show(player, dialog, false);
    }

    // -------------------------------------------------------------------------
    // 10. Remove Sponsor Confirmation (Owner or Admin, No Refund)
    // -------------------------------------------------------------------------

    public void openRemoveSponsorConfirm(Player player, PlayerWarp warp, Runnable onBack) {
        if (!ensureWarpStillExists(player, warp)) return;
        if (!warp.isSponsorActive()) {
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Warp &#7db597" + warp.getName() + " &fis not currently sponsored."));
            if (onBack != null) onBack.run();
            return;
        }
        int slot = warp.getSponsorSlot();
        long remSec = Math.max(0L, (warp.getSponsorExpiresAt() - System.currentTimeMillis()) / 1000L);

        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.NETHER_STAR), "&cRemove Sponsor: &#7db597" + warp.getName());
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&fAre you sure you want to remove &#7db597" + warp.getName()
                        + " &ffrom Sponsor Slot &#7db597#" + slot + "&f?\n"
                        + "&7Remaining time: &f" + TextUtil.formatDuration(remSec)
                        + "\n&cNo refund will be given."), 320));

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = List.of(
                ActionButton.builder(TextUtil.color("&#ffb3b3Yes, Remove Sponsor"))
                        .tooltip(TextUtil.color("&cRemoves sponsor slot #" + slot + " with NO refund."))
                        .width(180)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!ensureWarpStillExists(p, warp)) return;
                                    WarpManager.ActionResult r = warps.removeSponsorNoRefund(p, warp);
                                    p.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                                    if (onBack != null) onBack.run();
                                    else p.closeDialog();
                                });
                            }
                        }, cb))
                        .build()
        );

        ActionButton cancelBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fCancel"))
                .tooltip(TextUtil.color("&#7db597Click here &fto go back safely."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (onBack != null) onBack.run();
                            else runReturn(p);
                        });
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .build())
                .type(DialogType.multiAction(buttons, cancelBtn, 1)));

        show(player, dialog, false);
    }

    // -------------------------------------------------------------------------
    // 11. Sort Picker, Jump-to-Page, Create Warp, and Warp Stats Dialogs
    // -------------------------------------------------------------------------

    public void openSortPickerDialog(Player player, WarpGuiHolder holder) {
        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.HOPPER), "&#48ab76Choose Warp Sort");

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = new ArrayList<>();
        WarpSort current = holder.getSort();
        for (WarpSort sort : WarpSort.values()) {
            boolean active = (sort == current);
            String label = active ? "&#98fbcb✔ &f" + sort.getLabel() : "&f" + sort.getLabel();
            buttons.add(ActionButton.builder(TextUtil.color(label))
                    .tooltip(TextUtil.color("&#48ab76" + sort.getLabel()
                            + (active
                                    ? (sort == WarpSort.RANDOM
                                            ? "\n&aCurrently active\n\n&#7db597Click here &fto reshuffle!"
                                            : "\n&aCurrently active")
                                    : "\n\n&#7db597Click here &fto sort by " + sort.getLabel() + ".")))
                    .width(154)
                    .action(safeClick((res, aud) -> {
                        if (aud instanceof Player p) {
                            Bukkit.getScheduler().runTask(plugin, () -> {
                                p.closeDialog();
                                warps.setPlayerSort(p, sort);
                                plugin.getGuiManager().reopenWithSort(p, holder, sort);
                            });
                        }
                    }, cb))
                    .build());
        }

        sortLongestFirst(buttons);

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack to Warps"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return without changing sort."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            p.closeDialog();
                            plugin.getGuiManager().reopen(p, holder);
                        });
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 2)));

        show(player, dialog, false);
    }

    public void openJumpToPageDialog(Player player, WarpGuiHolder holder, String status) {
        int totalPages = Math.max(1, holder.getTotalPages());
        int currentPage = holder.getPage() + 1;

        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.PAPER), "&#48ab76Jump to Page");
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&7Enter a page number between &#48ab761 &7and &#48ab76" + totalPages + "&7 (currently on &f" + currentPage + "&7)."), 310));
        if (status != null) {
            bodies.add(DialogBody.plainMessage(TextUtil.color(status), 310));
        }

        TextDialogInput input = DialogInput.text("page", TextUtil.color("&#48ab76Page Number (1–" + totalPages + ")"))
                .width(220)
                .maxLength(5)
                .initial(String.valueOf(currentPage))
                .build();

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = List.of(
                ActionButton.builder(TextUtil.color("&fJump to Page"))
                        .tooltip(TextUtil.color("&#7db597Click here &fto open that page!"))
                        .width(180)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                String raw = res.getText("page");
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    int target;
                                    try {
                                        target = Integer.parseInt(raw == null ? "" : raw.trim());
                                    } catch (NumberFormatException e) {
                                        openJumpToPageDialog(p, holder, "&cPlease enter a valid number between 1 and " + totalPages + ".");
                                        return;
                                    }
                                    if (target < 1 || target > totalPages) {
                                        openJumpToPageDialog(p, holder, "&cPage must be between 1 and " + totalPages + ".");
                                        return;
                                    }
                                    p.closeDialog();
                                    plugin.getGuiManager().reopenWithPage(p, holder, target - 1);
                                });
                            }
                        }, cb))
                        .build()
        );

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack to Warps"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to the warps menu."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            p.closeDialog();
                            plugin.getGuiManager().reopen(p, holder);
                        });
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(input))
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 1)));

        show(player, dialog, status != null);
    }

    public void openCreateWarpDialog(Player player, Runnable returnAction) {
        if (returnAction != null) {
            lastReturnAction.put(player.getUniqueId(), returnAction);
        }
        openCreateWarpDialog(player, "", WarpCategory.SHOPS, "", null);
    }

    public void openCreateWarpDialog(Player player, String draftName, WarpCategory draftCat, String draftDesc, String status) {
        int owned = warps.getWarpsByOwner(player.getUniqueId()).size();
        int limit = warps.getWarpLimit(player);
        String limStr = limit == Integer.MAX_VALUE ? "∞" : String.valueOf(limit);
        org.bukkit.Location loc = player.getLocation();

        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.EMERALD), "&#48ab76Create Warp Here");
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&7Slots used: &#7db597" + owned + " &8/ &#7db597" + limStr
                        + " &8• &7Here: &f" + TextUtil.prettyWorld(loc.getWorld().getName())
                        + " &7(" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")"), 330));
        if (status != null) {
            bodies.add(DialogBody.plainMessage(TextUtil.color(status), 330));
        }

        WarpCategory selectedCat = draftCat != null ? draftCat : WarpCategory.SHOPS;
        List<SingleOptionDialogInput.OptionEntry> catEntries = new ArrayList<>();
        for (WarpCategory c : WarpCategory.values()) {
            catEntries.add(SingleOptionDialogInput.OptionEntry.create(
                    c.getId(), TextUtil.color("&#48ab76" + c.getDisplayName()), c == selectedCat));
        }

        List<DialogInput> inputs = List.of(
                DialogInput.text("name", TextUtil.color("&#48ab76Warp Name"))
                        .width(290)
                        .maxLength(plugin.getConfig().getInt("general.max-name-length", 30))
                        .initial(draftName != null ? draftName : "")
                        .build(),
                DialogInput.singleOption("category", TextUtil.color("&#48ab76Category"), catEntries)
                        .width(290)
                        .build(),
                DialogInput.text("desc", TextUtil.color("&#7db597Description &7(optional — colors & :sprites: supported)"))
                        .width(290)
                        .maxLength(240)
                        .initial(draftDesc != null ? draftDesc : "")
                        .build()
        );

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = List.of(
                ActionButton.builder(TextUtil.color("&#98fbcb✔ &fCreate Warp"))
                        .tooltip(TextUtil.color("&#7db597Click here &fto create this warp at your location!"))
                        .width(180)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                String rawName = res.getText("name");
                                String catId = res.getText("category");
                                String rawDesc = res.getText("desc");
                                WarpCategory chosen = WarpCategory.fromString(catId);
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    WarpManager.ActionResult r = warps.createWarp(p, rawName, chosen, rawDesc);
                                    if (r.ok() && r.warp() != null) {
                                        p.sendMessage(TextUtil.color(TextUtil.PREFIX + r.message()));
                                        openManageWarp(p, r.warp(), "&#48ab76✓ Warp created in " + chosen.getDisplayName() + "!", true);
                                    } else {
                                        openCreateWarpDialog(p, rawName, chosen, rawDesc, "&c✖ " + r.message());
                                    }
                                });
                            }
                        }, cb))
                        .build()
        );

        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack to Warps"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to the warps menu."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> runReturn(p));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(inputs)
                        .build())
                .type(DialogType.multiAction(buttons, backBtn, 1)));

        show(player, dialog, status != null);
    }

    public void openWarpStatsDialog(Player player, PlayerWarp warp) {
        if (!ensureWarpStillExists(player, warp)) return;

        int[] starCounts = new int[6];
        for (int s : warp.getRatings().values()) {
            if (s >= 1 && s <= 5) starCounts[s]++;
        }
        int totalRatings = warp.getRatingCount();

        StringBuilder ratingLines = new StringBuilder();
        if (totalRatings == 0) {
            ratingLines.append("&7No ratings yet.");
        } else {
            ratingLines.append(String.format(Locale.US, "&7Average: &e★ %.1f / 5.0 &7(%d ratings)\n", warp.getAverageRating(), totalRatings));
            for (int s = 5; s >= 1; s--) {
                int c = starCounts[s];
                int pct = (int) Math.round((c * 100.0) / totalRatings);
                int filledBars = Math.round((c * 10.0f) / totalRatings);
                String bar = "&#48ab76" + "■".repeat(filledBars) + "&8" + "■".repeat(10 - filledBars);
                ratingLines.append("&e").append(s).append("★ &8").append(bar)
                        .append(" &f").append(c).append(" &7(").append(pct).append("%)");
                if (s > 1) ratingLines.append("\n");
            }
        }

        StringBuilder overview = new StringBuilder();
        overview.append("&7Monthly Visits: &#7db597").append(String.format(Locale.US, "%,d", warp.getMonthlyVisits()))
                .append("  &8•  &7Total Visits: &f").append(String.format(Locale.US, "%,d", warp.getVisits()))
                .append("\n&7Favourites: &#48ab76").append(warp.getFavouriteCount())
                .append("  &8•  &7Web Map Pin: ").append(warp.isHiddenOnMap() ? "&cHidden" : "&#48ab76Visible");
        if (warp.isSponsorActive()) {
            long remSec = Math.max(0L, (warp.getSponsorExpiresAt() - System.currentTimeMillis()) / 1000L);
            overview.append("\n&e★ Sponsored Slot #").append(warp.getSponsorSlot())
                    .append(" &7— expires in &#7db597").append(TextUtil.formatDuration(remSec));
        }

        List<DialogBody> bodies = List.of(
                headerIcon(warps.resolveBaseIcon(warp)),
                DialogBody.plainMessage(TextUtil.color("&8• &#48ab76Warp Stats: &#7db597" + warp.getName() + " &8•"), 320),
                DialogBody.plainMessage(TextUtil.color(overview.toString()), 330),
                DialogBody.plainMessage(TextUtil.color(ratingLines.toString()), 330)
        );

        ClickCallback.Options cb = opts();
        ActionButton backBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fBack to Manage"))
                .tooltip(TextUtil.color("&#7db597Click here &fto return to Manage Warp."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openManageWarp(p, warp, null, true));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .build())
                .type(DialogType.notice(backBtn)));

        show(player, dialog, true);
    }

    // -------------------------------------------------------------------------
    // 12. Delete Confirmation
    // -------------------------------------------------------------------------

    public void openDeleteConfirm(Player player, PlayerWarp warp) {
        List<DialogBody> bodies = new ArrayList<>();
        addHeader(bodies, TextUtil.makeGlowingIcon(Material.BARRIER), "&cDelete Warp: &#7db597" + warp.getName());
        bodies.add(DialogBody.plainMessage(TextUtil.color(
                "&fAre you sure you want to permanently delete &#7db597" + warp.getName()
                        + "&f?\n&7This will remove its ratings, visits, and settings and cannot be undone."), 320));

        ClickCallback.Options cb = opts();
        List<ActionButton> buttons = List.of(
                ActionButton.builder(TextUtil.color("&#ffb3b3Yes, Delete Warp"))
                        .tooltip(TextUtil.color("&cPermanently deletes &f" + warp.getName()))
                        .width(180)
                        .action(safeClick((res, aud) -> {
                            if (aud instanceof Player p) {
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (!ensureWarpStillExists(p, warp)) return;
                                    WarpManager.ActionResult r = warps.deleteWarp(p, warp);
                                    p.closeDialog();
                                    p.sendMessage(TextUtil.color(TextUtil.PREFIX + r.message()));
                                });
                            }
                        }, cb))
                        .build()
        );

        ActionButton cancelBtn = ActionButton.builder(TextUtil.color("&#b8f2d0« &fCancel"))
                .tooltip(TextUtil.color("&#7db597Click here &fto go back safely."))
                .width(160)
                .action(safeClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> openManageWarp(p, warp, null, true));
                    }
                }, cb))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(net.kyori.adventure.text.Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .build())
                .type(DialogType.multiAction(buttons, cancelBtn, 1)));

        show(player, dialog, false);
    }
}
