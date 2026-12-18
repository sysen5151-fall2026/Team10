"""Exercise the demo's browser polling without Chrome or a running model."""
import unittest
from unittest.mock import Mock, call, patch

from live_demo import Browser, wait_for_driver_job


class DriverJobTests(unittest.TestCase):
    def setUp(self):
        self.browser = Mock(spec=Browser)
        self.browser.js.return_value = None
        self.submitted = {"id": "new", "assetName": "bus.jpg"}

    @patch("live_demo.time.sleep", return_value=None)
    def test_completed_low_confidence_job_proceeds_to_review(self, _sleep):
        old = {"id": "old", "assetName": "bus.jpg", "status": "COMPLETED"}
        other = {"id": "other", "assetName": "car.jpg"}
        result = dict(self.submitted, status="COMPLETED", analysisOutcome="LOW_CONFIDENCE")
        self.browser.api.side_effect = [
            [old], [other, old, self.submitted],
            dict(self.submitted, status="QUEUED", analysisOutcome="PENDING"),
            dict(self.submitted, status="PROCESSING", analysisOutcome="PENDING"),
            result,
        ]
        self.assertEqual(wait_for_driver_job(self.browser, "bus.jpg", {"old"}), result)
        self.assertEqual(self.browser.api.call_args_list, [call("jobs")] * 2 + [call("jobs/new")] * 3)

    def test_failed_job_reports_worker_error_immediately(self):
        self.browser.api.side_effect = [
            [self.submitted], dict(self.submitted, status="FAILED", errorMessage="Worker unavailable"),
        ]
        with self.assertRaisesRegex(AssertionError, "new.*FAILED.*Worker unavailable"):
            wait_for_driver_job(self.browser, "bus.jpg", set())

    def test_submission_error_stops_before_polling(self):
        self.browser.js.return_value = "No approved published release for this pipeline"
        with self.assertRaisesRegex(AssertionError, "No approved published release"):
            wait_for_driver_job(self.browser, "bus.jpg", set())
        self.browser.api.assert_not_called()


if __name__ == "__main__":
    unittest.main()
