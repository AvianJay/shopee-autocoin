"""桌面版回歸測試：只用暫存目錄、合成 XML 和模擬裝置，不連 ADB。"""
import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from datetime import timedelta
from pathlib import Path
from unittest.mock import Mock, patch

from autocoin import __main__ as cli
from autocoin.bot import Bot, StopBot
from autocoin.config import Config
from autocoin.device import (
    AppInBackground,
    DeadlineReached,
    Device,
    DeviceActionError,
    DeviceReadError,
)
from autocoin.screens import Screen, Task, detect, num, number_near, read_room
from autocoin.state import StateError, Store, local_now
from autocoin.ui import FREE_TEXT_IDS, PKG, Snapshot


def node(rid="", text="", children="", *, y=100, package=PKG, private=False):
    return (f'<node package="{package}" resource-id="{package}:id/{rid}" text="{text}" '
            f'password="{str(private).lower()}" bounds="[0,{y}][200,{y + 20}]">{children}</node>')


def snap(*nodes, package=PKG):
    return Snapshot("<hierarchy>" + "".join(nodes) + "</hierarchy>", package)


def room(name="主播", state="領取", result=""):
    return snap(node("tv_anchor_name", name), node("box_view_coin_streamer", children=(
        node("tv_coin_num", "0.35") + node("tv_state_btn", state, y=200))),
        node("tv_coin_claimed_content", result))


def panel(balance="6.00", watch=False):
    return snap(node(text="待提領蝦幣數"), node(text=balance, y=140), node(text="提領", y=300),
                node(text="0.25", y=440), node(text="領取" if watch else "", y=480),
                node(text="30分鐘"), node(text="90分鐘"))


def withdraw_page(balance="6.00", confirm=False):
    return snap(node(text=f"待提領蝦幣數：{balance}"), node(text="0.00"), node(text="1.00"),
                node(text="5.00"), node(text="10.00"), node(text="立即提領"),
                node(text="確認" if confirm else ""))


class TempCase(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.path = self.root / "state.json"


class StateAndCliTests(TempCase):
    def test_status_does_not_start_device_or_create_files(self):
        output = io.StringIO()
        with (patch.object(cli, "ROOT", self.root), patch.object(cli, "operate") as operate,
              patch.object(sys, "argv", ["autocoin", "status"]), redirect_stdout(output)):
            cli.main()
        operate.assert_not_called()
        self.assertIn(local_now().date().isoformat(), output.getvalue())
        self.assertEqual([], list(self.root.iterdir()))

    def test_invalid_limits_rejected_before_opening_device(self):
        for args in (["--hours", "0"], ["--hours", "-1"], ["--hours", "inf"], ["--hours", "nan"],
                     ["--adb-port", "0"], ["--adb-port", "65536"], ["panel", "--hours", "1"]):
            with (self.subTest(args=args), patch.object(cli, "ROOT", self.root),
                  patch.object(sys, "argv", ["autocoin", *args]), patch.object(cli, "operate") as operate,
                  redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error):
                cli.main()
            self.assertEqual(2, error.exception.code)
            operate.assert_not_called()

    def test_single_writer_is_released_after_exception(self):
        with self.assertRaises(KeyboardInterrupt), cli.desktop_session(self.root):
            with self.assertRaises(StateError), cli.desktop_session(self.root):
                self.fail("duplicate writer")
            raise KeyboardInterrupt
        with cli.desktop_session(self.root):
            self.assertFalse(self.path.exists())

    def test_malformed_state_is_not_replaced_with_fresh_limits(self):
        for data in ("{", "[]", '{"date":"bad"}',
                     json.dumps({"date": local_now().date().isoformat(), "coin_total": float("nan")}),
                     json.dumps({"date": local_now().date().isoformat(), "withdrawals": -1}),
                     json.dumps({"date": local_now().date().isoformat(), "rooms": {"A": {"claims": "0"}}}),
                     json.dumps({"date": (local_now().date() + timedelta(days=1)).isoformat()})):
            with self.subTest(data=data):
                self.path.write_text(data, encoding="utf-8")
                with self.assertRaises(StateError):
                    Store(self.path)
                self.assertEqual(data, self.path.read_text(encoding="utf-8"))

    def test_partial_legacy_state_is_usable_and_limits_survive_restart(self):
        self.path.write_text(json.dumps({"date": local_now().date().isoformat(), "rooms": {"A": {"watched": True}},
                                         "wheel_spins": 10, "coin_claims": 100, "extra": 123}), encoding="utf-8")
        store = Store(self.path)
        self.assertTrue(store.day.wheel_done)
        self.assertTrue(store.day.coin_limit_hit)
        self.assertEqual(0, store.day.room("A")["claims"])
        self.assertFalse(store.day.withdrawal_pending)
        store.save()
        self.assertTrue(Store(self.path).day.room("A")["watched"])

    def test_failed_replace_preserves_last_good_file_and_cleans_temporary_file(self):
        store = Store(self.path)
        store.day.pending = 5.25
        store.save()
        store.day.pending = 1.25
        with patch.object(Path, "replace", side_effect=OSError), self.assertRaises(StateError):
            store.save()
        self.assertEqual(5.25, Store(self.path).day.pending)
        self.assertEqual([self.path], list(self.root.iterdir()))

    def test_old_day_resets_and_summary_is_read_only(self):
        data = json.dumps({"date": (local_now().date() - timedelta(days=1)).isoformat(),
                           "withdrawals": 3, "withdrawal_pending": True})
        self.path.write_text(data, encoding="utf-8")
        store = Store(self.path)
        self.assertEqual(0, store.day.withdrawals)
        self.assertFalse(store.day.withdrawal_pending)
        self.assertEqual(data, self.path.read_text(encoding="utf-8"))


class SnapshotTests(unittest.TestCase):
    def test_first_duplicate_id_and_scoped_queries_are_preserved(self):
        s = snap(node("A", children=node("button", "one")), node("B", children=node("button", "two")))
        self.assertEqual("one", s.id("button").text)
        self.assertEqual(["one", "two"], [n.text for n in s.by_id("button")])
        self.assertEqual("two", s.id("B").find("button").text)
        s.by_id("button").clear()
        self.assertEqual(2, len(s.by_id("button")))

    def test_ignore_chat_titles_and_other_packages(self):
        chat = node("public_screen_view", children=node(text="立即提領") + node(text="900", y=138))
        s = snap(chat, node("tv_anchor_name", "待提領蝦幣數"), node("tv_live_title", "確認"),
                 node("label", "餘額"), node(text="1.25", y=155),
                 node(text="foreign", package="other"),
                 node(text="private", private=True, children=node("hidden", "nested")))
        self.assertEqual(Screen.ROOM, detect(s))
        self.assertIsNone(s.text("確認"))
        self.assertEqual(["餘額", "1.25"], s.texts_excluding(FREE_TEXT_IDS))
        self.assertEqual(1.25, number_near(s, s.id("label"), below=True))
        self.assertNotIn("foreign", s.xml)
        self.assertNotIn("private", s.xml)
        self.assertNotIn("nested", s.xml)
        self.assertIsNone(s.id("hidden"))

    def test_timer_and_numeric_validation(self):
        self.assertEqual(359, Task(state=" 05:59 ").seconds)
        self.assertIsNone(Task(state="00:60").seconds)
        self.assertIsNone(Task(state="9" * 5000 + ":00").seconds)
        self.assertIsNone(num("9" * 400))
        self.assertEqual(0.0, num("0.00"))

    def test_unexpected_dtd_is_rejected(self):
        with self.assertRaises(ValueError):
            Snapshot("<!DOCTYPE hierarchy><hierarchy/>", PKG)


class DeviceTests(unittest.TestCase):
    def setUp(self):
        self.dev = Device.__new__(Device)
        self.dev.d = Mock()
        self.dev.d.app_current.return_value = {"package": PKG}
        self.dev.screen_on = Mock(return_value=True)
        self.dev.locked = Mock(return_value=False)
        self.dev.connect = Mock()

    def test_unacknowledged_tap_never_replayed(self):
        self.dev.d.click.side_effect = TimeoutError
        with self.assertRaises(DeviceActionError):
            self.dev.tap(100, 200)
        self.dev.d.click.assert_called_once()
        self.dev.connect.assert_not_called()

    def test_read_is_retried_after_reconnect(self):
        self.dev.d.app_current.side_effect = [TimeoutError, {"package": PKG}]
        with patch("autocoin.device.time.sleep"):
            self.assertEqual(PKG, self.dev.current()["package"])
        self.dev.connect.assert_called_once()

    def test_reconnect_during_screen_check_discards_old_action(self):
        original = self.dev.d
        replacement = Mock()
        replacement.app_current.return_value = {"package": PKG}

        def reconnect():
            self.dev.d = replacement
            return True

        self.dev.screen_on.side_effect = reconnect
        with self.assertRaises(AppInBackground):
            self.dev.tap(100, 200)
        original.click.assert_not_called()
        replacement.click.assert_not_called()

    def test_invalid_snapshot_is_a_read_failure_and_never_triggers_a_tap(self):
        self.dev.d.dump_hierarchy.return_value = "<invalid"
        with self.assertRaises(DeviceReadError):
            self.dev.snapshot()
        self.dev.d.click.assert_not_called()

    def test_new_session_requires_fresh_snapshot_before_action(self):
        self.dev.d.dump_hierarchy.return_value = room().xml
        self.dev.snapshot()
        self.dev.d = Mock()
        self.dev.d.app_current.return_value = {"package": PKG}
        self.dev.d.dump_hierarchy.return_value = room().xml
        with self.assertRaises(AppInBackground):
            self.dev.tap(100, 200)
        self.dev.d.click.assert_not_called()
        self.dev.snapshot()
        self.dev.tap(100, 200)
        self.dev.d.click.assert_called_once()

    def test_missing_or_invalid_button_never_taps_the_origin(self):
        invalid = snap(f'<node package="{PKG}" resource-id="button" bounds="unknown"/>')
        for button in (None, invalid.id("button")):
            with self.assertRaises(DeviceReadError):
                self.dev.tap_node(button)
        self.dev.d.click.assert_not_called()

    def test_deadline_bounds_reconnect_backoff(self):
        self.dev.deadline = 7
        self.dev.d.app_current.side_effect = TimeoutError
        with (patch("autocoin.device.time.sleep") as sleep,
              patch("autocoin.device.time.monotonic", side_effect=[6, 6, 7]),
              self.assertRaises(DeadlineReached)):
            self.dev.current()
        sleep.assert_called_once_with(1)
        self.dev.connect.assert_not_called()

    def test_foreign_locked_and_unknown_screens_block_actions(self):
        for package in ("android", "com.android.launcher", ""):
            self.dev.d.app_current.return_value = {"package": package}
            with self.assertRaises(AppInBackground):
                self.dev.back()
        self.dev.d.app_current.return_value = {"package": PKG}
        self.dev.locked.return_value = True
        with self.assertRaises(AppInBackground):
            self.dev.tap(100, 200)
        self.dev.d.press.assert_not_called()
        self.dev.d.click.assert_not_called()

    def test_deadline_during_foreground_check_cancels_action(self):
        self.dev.deadline = 5
        with patch("autocoin.device.time.monotonic", side_effect=[4, 5]), self.assertRaises(DeadlineReached):
            self.dev.tap(100, 200)
        self.dev.d.click.assert_not_called()


class BotTests(TempCase):
    def setUp(self):
        super().setUp()
        self.dev = Mock(spec=Device)
        self.dev.last_toast.return_value = ""
        self.dev.screen_on.return_value = True
        self.dev.locked.return_value = False
        self.dev.current.return_value = {"package": PKG}
        self.store = Store(self.path)
        cfg = Config()
        cfg.log_dir = str(self.root)
        cfg.withdraw = True
        self.bot = Bot(cfg, self.dev, self.store)
        self.now = 100.0
        def sleep(seconds):
            self.now += seconds
            if self.now > 200:
                raise KeyboardInterrupt("scripted time budget exceeded")
        self.enterContext(patch("autocoin.bot._sleep", side_effect=sleep))
        self.enterContext(patch("autocoin.bot.time.monotonic", side_effect=lambda: self.now))

    def test_time_limit_interrupts_long_wait_without_followup_actions(self):
        self.dev.current.return_value = {"package": "android"}
        self.dev.home_package.return_value = "launcher"
        self.bot.run(hours=2 / 3600)
        self.assertAlmostEqual(102, self.now)
        self.dev.launch.assert_not_called()
        self.dev.back.assert_not_called()
        self.dev.snapshot.assert_not_called()
        self.dev.tap.assert_not_called()

    def test_timed_run_cannot_leave_a_room_or_open_a_panel_after_timeout(self):
        self.store.day.last_panel = 10**12
        self.dev.snapshot.return_value = room(state="09:00")
        self.bot.run(hours=1 / 3600)
        self.assertAlmostEqual(101, self.now)
        self.dev.tap.assert_not_called()
        self.dev.back.assert_not_called()

    def test_landing_on_launcher_mid_run_does_not_relaunch(self):
        self.dev.current.return_value = {"package": "launcher"}
        self.dev.home_package.return_value = "launcher"
        self.bot.end = self.now + 2
        with self.assertRaises(DeadlineReached):
            self.bot.ensure_app()
        self.dev.launch.assert_not_called()

    def test_explicit_start_may_launch_from_home_only_once(self):
        self.dev.current.return_value = {"package": "launcher"}
        self.dev.home_package.return_value = "launcher"
        self.bot.run(hours=15 / 3600)
        self.dev.launch.assert_called_once_with("launcher")
        self.dev.back.assert_not_called()
        self.dev.snapshot.assert_not_called()

    def test_hundredth_claim_stops_even_without_a_limit_toast(self):
        self.store.day.coin_claims = 99
        self.dev.snapshot.return_value = room(result="成功領取 0.35")
        for _ in range(2):
            self.assertEqual("daily_limit", self.bot.claim(read_room(room())))
        self.dev.tap.assert_called_once()
        self.assertEqual(100, self.store.day.coin_claims)
        self.assertTrue(Store(self.path).day.coin_limit_hit)

    def test_changed_room_or_explicit_failure_is_not_credited(self):
        for current, reason in [(room("另一間", result="成功領取 0.35"), "switched"),
                                (room(result="領取未成功"), "claim_unknown"),
                                (room("", "06:00", "成功領取 0.35"), "claim_unknown")]:
            self.dev.snapshot.return_value = current
            self.assertEqual(reason, self.bot.claim(read_room(room())))
        self.assertEqual(0, self.store.day.coin_claims)
        self.assertEqual(3, self.dev.tap.call_count)

    def test_risk_wins_over_success_but_chat_is_not_a_warning(self):
        self.dev.snapshot.return_value = snap(node("public_screen_view", children=node(text="偵測到風險活動")))
        self.bot.snapshot()
        self.dev.snapshot.return_value = room(result="成功領取 0.35")
        self.dev.last_toast.return_value = "偵測到風險活動"
        with self.assertRaises(StopBot):
            self.bot.claim(read_room(room()))
        self.assertEqual(0, self.store.day.coin_claims)

    def test_limit_toast_propagates_to_the_outer_loop(self):
        self.store.day.last_panel = 10**12
        self.dev.snapshot.return_value = room()
        self.dev.last_toast.return_value = "您已達領取上限"
        self.assertEqual(("daily_limit", "主播"), self.bot.stay("coins"))
        self.dev.tap.assert_called_once()
        self.assertTrue(Store(self.path).day.coin_limit_hit)

    def test_no_submit_on_stale_balance(self):
        self.dev.snapshot.side_effect = [withdraw_page(), withdraw_page(), withdraw_page("4.00")]
        self.bot.withdraw(panel())
        self.assertEqual(["提領", "5.00"], [c.args[0].text for c in self.dev.tap_node.call_args_list])
        self.assertFalse(self.store.day.withdrawal_pending)

    def test_disabled_or_exhausted_withdrawals_do_not_tap(self):
        self.bot.cfg.withdraw = False
        self.bot.withdraw(panel(), final=True)
        self.bot.cfg.withdraw = True
        self.store.day.withdrawals = 3
        self.bot.withdraw(panel(), final=True)
        self.dev.tap_node.assert_not_called()

    def test_failed_guard_write_prevents_submission(self):
        self.dev.snapshot.side_effect = [withdraw_page()] * 3
        with patch.object(self.store, "save", side_effect=StateError("write failure")), self.assertRaises(StateError):
            self.bot.withdraw(panel())
        self.assertEqual(["提領", "5.00"], [c.args[0].text for c in self.dev.tap_node.call_args_list])

    def test_missing_current_balance_never_uses_a_prior_balance(self):
        self.store.day.pending = 6
        self.bot.withdraw(panel(""))
        self.dev.tap_node.assert_not_called()

    def test_submit_interruption_survives_restart_and_blocks_repeat(self):
        self.dev.snapshot.side_effect = [withdraw_page(), withdraw_page(), withdraw_page()]
        self.dev.tap_node.side_effect = [None, None, DeviceActionError("uncertain")]
        with self.assertRaises(DeviceActionError):
            self.bot.withdraw(panel())
        restored = Store(self.path)
        self.assertTrue(restored.day.withdrawal_pending)
        self.assertEqual(0, restored.day.withdrawals)
        self.bot.store = restored
        self.bot.withdraw(panel())
        self.assertEqual(3, self.dev.tap_node.call_count)

    def test_stuck_confirmation_tapped_only_once(self):
        self.dev.snapshot.side_effect = [withdraw_page()] * 3 + [withdraw_page(confirm=True)] * 10
        self.bot.withdraw(panel())
        self.assertEqual(["提領", "5.00", "立即提領", "確認"], [c.args[0].text for c in self.dev.tap_node.call_args_list])
        self.assertTrue(Store(self.path).day.withdrawal_pending)
        self.assertEqual(0, self.store.day.withdrawals)

    def test_exact_debit_is_persisted(self):
        self.dev.snapshot.side_effect = [withdraw_page()] * 3 + [withdraw_page("1.00")]
        self.bot.withdraw(panel())
        day = Store(self.path).day
        self.assertFalse(day.withdrawal_pending)
        self.assertEqual((1, 5, 1), (day.withdrawals, day.withdrawn, day.pending))

    def test_watch_rewards_require_observed_balance_growth(self):
        self.bot.cfg.withdraw = False
        for new_amount, expected in [("6.00", 0.0), ("6.25", 0.25)]:
            self.dev.snapshot.side_effect = [panel(watch=True), panel(watch=True), panel(new_amount), room()]
            self.bot.panel_tasks()
            self.assertEqual(expected, self.store.day.watch_total)
            self.assertEqual(30, self.store.day.watch_minutes)


if __name__ == "__main__":
    unittest.main()
