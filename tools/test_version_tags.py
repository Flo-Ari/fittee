import unittest
from pathlib import Path
from subprocess import CalledProcessError
from unittest.mock import call, patch

import retain_version_tags as retention


class VersionTagTest(unittest.TestCase):
    def test_numeric_order_and_only_formal_tags(self):
        tags = {name: "sha" for name in ("v2.0.0", "v1.10.0", "v1.9.2", "v1.9.1", "v1.8.0", "v2.1.0-rc.1", "internal")}
        self.assertEqual(retention.version_order(tags), ["v2.0.0", "v1.10.0", "v1.9.2", "v1.9.1", "v1.8.0"])
        self.assertEqual(retention.retention_plan(tags, "v2.0.0", []), (["v1.9.1", "v1.8.0"], []))

    def test_keep_all_below_three_and_keep_github_locked_tags(self):
        self.assertEqual(retention.retention_plan({"v0.1.0": "sha"}, "v0.1.0", []), ([], []))
        tags = {f"v0.{index}.0": "sha" for index in range(1, 6)}
        releases = [{"tag_name": "v0.2.0", "immutable": True}, {"tag_name": "v0.1.0", "immutable": False}]
        self.assertEqual(retention.retention_plan(tags, "v0.5.0", releases), (["v0.1.0"], ["v0.2.0"]))
        with self.assertRaises(ValueError):
            retention.retention_plan(tags, "v0.2.0", releases)

    def test_restores_original_tag_if_linked_release_asset_verification_fails(self):
        tags = {f"v0.{i}.0": f"sha{i}" for i in range(1, 5)}
        rows = [{"id": 1, "tag_name": "v0.1.0", "draft": False, "prerelease": False, "assets": []}]
        remaining = {tag: sha for tag, sha in tags.items() if tag != "v0.1.0"}
        old_ref = "refs/tags/v0.1.0"
        expected = "refs/fittee-retention/v0.1.0"
        with (patch.object(retention, "verify_release", return_value=4),
              patch.object(retention, "latest_release", return_value={"id": 4}),
              patch.object(retention, "releases", return_value=rows),
              patch.object(retention, "remote_versions", side_effect=[tags, remaining]),
              patch.object(retention, "check_public_assets", side_effect=[None, CalledProcessError(1, "curl")]),
              patch.object(retention, "run", side_effect=["", "sha1", "", ""]) as runner):
            with self.assertRaises(CalledProcessError):
                retention.prune("v0.4.0", Path("build-tools"), True)
        self.assertEqual(runner.call_args_list[-2:], [
            call("git", "push", "--atomic", f"--force-with-lease={old_ref}:sha1", retention.REMOTE, f":{old_ref}"),
            call("git", "push", "--atomic", f"--force-with-lease={old_ref}:", retention.REMOTE, f"{expected}:{old_ref}"),
        ])


if __name__ == "__main__":
    unittest.main()
