"""Purely local checks. SDK stubs validate the request shapes without AWS access."""
import io
import json
import re
import unittest
import zipfile
from unittest.mock import Mock

import boto3
from botocore.stub import Stubber, ANY

from deploy import FAMILIES, ROOT, install, package, schedules, seed, verify_firebase
from stack import FUNCTIONS, REGION, function, template


class InfraTest(unittest.TestCase):
    def setUp(self):
        self.session = boto3.Session(aws_access_key_id="local", aws_secret_access_key="test", region_name=REGION)
        self.role = "arn:aws:iam::111122223333:role/test"

    def test_lambda_packages(self):
        jar = io.BytesIO()
        with zipfile.ZipFile(jar, "w") as server:
            for name in FUNCTIONS:
                server.writestr(f"de/respool/server/{name}Handler.class", b"test")

        def archive(config=None):
            buf = io.BytesIO()
            with zipfile.ZipFile(buf, "w") as files:
                files.writestr("lib/server.jar", jar.getvalue())
                if config is not None:
                    files.writestr("google-wif.json", config)
            return Mock(read_bytes=Mock(return_value=buf.getvalue()))

        wif = Mock()
        wif.read_bytes.return_value = json.dumps({
            "type": "external_account",
            "subject_token_type": "urn:ietf:params:aws:token-type:aws4_request",
            "credential_source": {"environment_id": "aws1"},
            "service_account_impersonation_url": "https://iamcredentials.googleapis.com/test",
        }).encode()
        base = archive()
        dispatch = archive(wif.read_bytes())
        self.assertEqual(package(base), base.read_bytes())
        self.assertEqual(package(dispatch, wif), dispatch.read_bytes())
        with self.assertRaisesRegex(ValueError, "Unexpected WIF"):
            package(dispatch)
        wif.read_bytes.return_value = b'{"type":"service_account"}'
        with self.assertRaisesRegex(ValueError, "differs"):
            package(dispatch, wif)
        with self.assertRaisesRegex(ValueError, "external account"):
            package(archive(wif.read_bytes()), wif)

    def test_seed(self):
        manual = (ROOT / "docs/server/templates/familien.md").read_text()
        items = [json.loads(block) for block in re.findall(r"```json\n(.*?)\n```", manual, re.DOTALL)]
        self.assertEqual(FAMILIES, {
            row["sk"]["S"]: {"name": row["name"]["S"], "enabled": row["enabled"]["BOOL"]}
            for row in items
        })
        self.assertEqual(17, sum(f["enabled"] for f in FAMILIES.values()))
        table = Mock()
        seed(table)
        self.assertEqual(25, table.put_item.call_count)
        for args in table.put_item.call_args_list:
            self.assertEqual(args.kwargs["ConditionExpression"], "attribute_not_exists(pk)")

    def test_android_project_matches_dispatch(self):
        config = {"project_info": {"project_id": "expected"}, "client": [
            {"client_info": {"android_client_info": {"package_name": "de.respool"}}}]}
        verify_firebase(config, "expected")
        with self.assertRaises(ValueError):
            verify_firebase(config, "different")
        with self.assertRaises(ValueError):
            verify_firebase({**config, "client": []}, "expected")
        other = {"client_info": {"android_client_info": {"package_name": "de.example"}}}
        with self.assertRaisesRegex(ValueError, "de.respool"):
            verify_firebase({**config, "client": [other]}, "expected")
        verify_firebase({**config, "client": [other, *config["client"]]}, "expected")

    def test_template(self):
        resources = template()["Resources"]
        self.assertEqual(["de.respool://callback"], resources["Android"]["Properties"]["CallbackURLs"])
        self.assertFalse(resources["Identities"]["Properties"]["AllowUnauthenticatedIdentities"])
        self.assertEqual("PROVISIONED", resources["Data"]["Properties"]["BillingMode"])
        for role in ["PollRole", "DispatchRole", "ApiRole"]:
            policies = resources[role]["Properties"]["Policies"][0]["PolicyDocument"]["Statement"]
            if role == "ApiRole":
                self.assertNotIn("HEAD_INDEX", json.dumps(policies))
            for entry in policies:
                if "dynamodb:PutItem" in entry["Action"]:
                    self.assertNotIn("FAMILY_CONFIG", json.dumps(entry))

    def test_install(self):
        lam = self.session.client("lambda")
        with Stubber(lam) as stub:
            stub.add_client_error("get_function_configuration", "ResourceNotFoundException")
            stub.add_response("create_function", {}, dict(FunctionName=function("Poll"), Role=self.role,
                Runtime="java21", Handler="de.respool.server.PollHandler", Timeout=90,
                Environment=ANY, MemorySize=512, Code={"ZipFile": b"test"}))
            stub.add_response("get_function", {"Configuration": {"State": "Active"}})
            stub.add_response("put_function_event_invoke_config", {})
            install(lam, "Poll", b"test", {}, self.role)
            stub.assert_no_pending_responses()

    def test_schedules_initially_disabled(self):
        services = {service: self.session.client(service) for service in ("lambda", "scheduler", "cloudwatch")}
        session = Mock()
        session.client.side_effect = services.__getitem__
        with Stubber(services["lambda"]) as lam, Stubber(services["scheduler"]) as scheduler, \
                Stubber(services["cloudwatch"]) as cw:
            for name in ["Poll", "Dispatch"]:
                arn = "arn:aws:lambda:eu-central-1:111122223333:function:" + function(name)
                lam.add_response("get_function_configuration", dict(FunctionArn=arn))
                scheduler.add_client_error("get_schedule", "ResourceNotFoundException")
                scheduler.add_response("create_schedule", {"ScheduleArn": "arn:aws:scheduler:eu-central-1:111122223333:schedule/default/test"},
                    dict(Name=function(name), State="DISABLED", Target=ANY, ScheduleExpression=ANY,
                         FlexibleTimeWindow=ANY, ScheduleExpressionTimezone="UTC"))
            cw.add_response("delete_alarms", {})
            schedules(session, {"Scheduler": self.role}, False)
            scheduler.assert_no_pending_responses()

    def test_heartbeat_counts_successful_measurements(self):
        services = {service: Mock() for service in ("lambda", "scheduler", "cloudwatch")}
        session = Mock()
        session.client.side_effect = services.__getitem__
        services["lambda"].get_function_configuration.return_value = {"FunctionArn": "expected"}
        services["scheduler"].get_schedule.return_value = {"Target": {"Arn": "expected"}}
        schedules(session, {"Scheduler": self.role, "Alerts": "topic"}, True)
        settings = services["cloudwatch"].put_metric_alarm.call_args.kwargs
        metric = template()["Resources"]["SuccessfulPollFilter"]["Properties"]["MetricTransformations"][0]
        self.assertEqual("$.done", metric["MetricValue"])
        self.assertEqual(metric["MetricName"], settings["MetricName"])
        self.assertEqual(metric["MetricNamespace"], settings["Namespace"])
        self.assertEqual(1200, settings["Period"] * settings["EvaluationPeriods"])
        self.assertEqual("breaching", settings["TreatMissingData"])


if __name__ == "__main__":
    unittest.main()
