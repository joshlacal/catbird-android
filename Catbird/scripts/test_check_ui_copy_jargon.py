#!/usr/bin/env python3
"""Unit tests for check-ui-copy-jargon.py."""

from __future__ import annotations

import contextlib
import importlib.util
import io
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT_PATH = Path(__file__).resolve().parent / "check-ui-copy-jargon.py"


def _load_module():
    spec = importlib.util.spec_from_file_location("check_ui_copy_jargon", SCRIPT_PATH)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


jargon = _load_module()


class CheckUiCopyJargonTest(unittest.TestCase):
    def _write_res_tree(self, root: Path, files: dict[str, str]) -> Path:
        for rel_path, content in files.items():
            target = root / rel_path
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(content, encoding="utf-8")
        return root

    def _run_main(self, *argv: str) -> tuple[int, str, str]:
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            status = jargon.main(list(argv))
        return status, out.getvalue(), err.getvalue()

    def test_clean_resources_pass(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            res_dir = self._write_res_tree(
                Path(tmp),
                {
                    "values/strings.xml": (
                        '<?xml version="1.0" encoding="utf-8"?>\n'
                        "<resources>\n"
                        '    <string name="ok_copy">Encrypted chat history and account backups.</string>\n'
                        '    <string name="ok_invite">Invite (%1$s)</string>\n'
                        "</resources>\n"
                    ),
                    "values-es/strings.xml": (
                        '<?xml version="1.0" encoding="utf-8"?>\n'
                        "<resources>\n"
                        '    <string name="ok_copy">Historial de chat cifrado.</string>\n'
                        "</resources>\n"
                    ),
                },
            )
            status, out, err = self._run_main("--res-dir", str(res_dir))
            self.assertEqual(status, 0, err)
            self.assertIn("0 UI copy jargon violations", out)
            self.assertEqual(err, "")

    def test_detects_every_blocked_term_with_line_key_and_term(self) -> None:
        samples = [
            ("k_partridge", "Deleting Partridge encrypted backups", "Partridge"),
            ("k_mls", "Your encrypted MLS chat history", "MLS"),
            ("k_wrap_key", "Wrap Key &amp; Invite (%1$s)", "Wrap Key"),
            ("k_sealing", "Sealing…", "Sealing…"),
            ("k_oob", "Compare this safety number out-of-band", "out-of-band"),
            ("k_repin", "Verify &amp; Re-pin", "re-pin"),
            ("k_repinning", "re-pinning unlocks in 2 hours", "re-pin"),
            ("k_url_frag", "Secret stored in the URL fragment", "URL fragment"),
            ("k_key_pkg", "System notifications (key package refresh)", "key package"),
        ]
        lines = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
        for key, value, _ in samples:
            lines.append(f'    <string name="{key}">{value}</string>')
        lines.append("</resources>\n")

        with tempfile.TemporaryDirectory() as tmp:
            res_dir = self._write_res_tree(
                Path(tmp),
                {"values/jargon.xml": "\n".join(lines)},
            )
            status, _, err = self._run_main("--res-dir", str(res_dir))
            self.assertEqual(status, 1)
            for idx, (key, _, term) in enumerate(samples, start=3):
                self.assertIn(f"jargon.xml:{idx}: [{key}] matched blocked term '{term}'", err)

    def test_allowlisted_keys_are_exempt(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            res_dir = self._write_res_tree(
                Path(tmp),
                {
                    "values/diagnostics.xml": (
                        '<?xml version="1.0" encoding="utf-8"?>\n'
                        "<resources>\n"
                        '    <string name="archive_browser_diagnostic_data">MLS Partridge diagnostic</string>\n'
                        '    <string name="settings_detail_host_atproto_value_did">Host: _atproto.%1$s</string>\n'
                        "</resources>\n"
                    ),
                },
            )
            status, _, err = self._run_main("--res-dir", str(res_dir))
            self.assertEqual(status, 0, err)

    def test_plurals_and_xml_comments(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            res_dir = self._write_res_tree(
                Path(tmp),
                {
                    "values/plurals.xml": (
                        '<?xml version="1.0" encoding="utf-8"?>\n'
                        "<resources>\n"
                        "    <!-- Partridge MLS comment should be ignored -->\n"
                        '    <plurals name="bad_plural">\n'
                        '        <item quantity="one">1 key package ready</item>\n'
                        '        <item quantity="other">%1$d items ready</item>\n'
                        "    </plurals>\n"
                        "</resources>\n"
                    ),
                },
            )
            status, _, err = self._run_main("--res-dir", str(res_dir))
            self.assertEqual(status, 1)
            self.assertIn("plurals.xml:5: [bad_plural] matched blocked term 'key package'", err)
            self.assertNotIn("Partridge", err)

    def test_repository_resources_pass_cli(self) -> None:
        proc = subprocess.run(
            [sys.executable, str(SCRIPT_PATH)],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("0 UI copy jargon violations", proc.stdout)


if __name__ == "__main__":
    unittest.main()
