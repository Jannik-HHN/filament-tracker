"""Offline by default. Only explicit commands with a matching account ID access AWS."""
import argparse
import io
import json
from pathlib import Path
import re
import time
import zipfile

from stack import FUNCTIONS, PREFIX, REGION, TABLE, function, template

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
DIST = ROOT / "server/build/distributions"
WIF = HERE / "local/google-wif.json"
ASSET = ROOT / "app/src/main/assets/cloud.json"
GOOGLE_SERVICES = ROOT / "app/google-services.json"
FAMILIES = json.loads((HERE / "families.json").read_text())


def verify_firebase(settings, project=None):
    packages = [c.get("client_info", {}).get("android_client_info", {}).get("package_name")
                for c in settings.get("client", [])]
    if "de.respool" not in packages:
        raise ValueError("Register de.respool in Firebase and replace app/google-services.json "
                         "(docs/server/manuell.md, section 8.1).")
    configured = settings.get("project_info", {}).get("project_id")
    if not configured or (project and configured != project):
        raise ValueError("Firebase project ID missing or different from --firebase-project")


def package(path, wif=None):
    code = path.read_bytes()
    if len(code) >= 50 * 1024**2:
        raise ValueError("Lambda ZIP too large for direct upload")
    with zipfile.ZipFile(io.BytesIO(code)) as archive:
        if sum(x.file_size for x in archive.infolist()) >= 250 * 1024**2:
            raise ValueError("Unpacked Lambda package too large")
        with zipfile.ZipFile(io.BytesIO(archive.read("lib/server.jar"))) as server:
            for name in FUNCTIONS:
                server.getinfo(f"de/respool/server/{name}Handler.class")
        if wif is None:
            if "google-wif.json" in archive.namelist():
                raise ValueError("Unexpected WIF configuration in base ZIP")
        else:
            if archive.read("google-wif.json") != wif.read_bytes():
                raise ValueError("Dispatch ZIP differs from local WIF configuration")
            config = json.loads(archive.read("google-wif.json"))
            if (config.get("type") != "external_account" or
                    config.get("subject_token_type") != "urn:ietf:params:aws:token-type:aws4_request" or
                    config.get("credential_source", {}).get("environment_id") != "aws1" or
                    not config.get("service_account_impersonation_url") or "private_key" in config):
                raise ValueError("Expected Google AWS external account configuration")
    return code


def outputs(cfn):
    stack = cfn.describe_stacks(StackName=PREFIX)["Stacks"][0]
    return {entry["OutputKey"]: entry["OutputValue"] for entry in stack["Outputs"]}


def provision(cfn, email):
    from botocore.exceptions import ClientError
    args = dict(StackName=PREFIX, TemplateBody=json.dumps(template()),
                Capabilities=["CAPABILITY_IAM"],
                Parameters=[{"ParameterKey": "Email", "ParameterValue": email}])
    try:
        cfn.describe_stacks(StackName=PREFIX)
    except ClientError as error:
        if "does not exist" not in str(error):
            raise
        cfn.create_stack(**args)
        action = "create"
    else:
        try:
            cfn.update_stack(**args)
        except ClientError as error:
            if "No updates are to be performed" in str(error):
                return outputs(cfn)
            raise
        action = "update"
    cfn.get_waiter("stack_" + action + "_complete").wait(StackName=PREFIX)
    return outputs(cfn)


def seed(table):
    for slug, family in FAMILIES.items():
        try:
            table.put_item(Item={"pk": "FAMILY_CONFIG", "sk": slug, **family},
                           ConditionExpression="attribute_not_exists(pk)")
        except table.meta.client.exceptions.ConditionalCheckFailedException:
            pass  # Keep the administrator's changes across deployments.


def install(lam, name, code, env, role):
    fn = function(name)
    args = dict(FunctionName=fn, Runtime="java21", Role=role, MemorySize=512,
                Handler=f"de.respool.server.{name}Handler",
                Timeout=FUNCTIONS[name], Environment={"Variables": {"TABLE": TABLE, **env}})
    try:
        info = lam.get_function_configuration(FunctionName=fn)
    except lam.exceptions.ResourceNotFoundException:
        for attempt in range(10):
            try:
                lam.create_function(**args, Code={"ZipFile": code})
                break
            except lam.exceptions.InvalidParameterValueException as error:
                if "assumed" not in str(error) or attempt == 9:
                    raise
                time.sleep(3)
        lam.get_waiter("function_active_v2").wait(FunctionName=fn)
    else:
        if info["Role"] != role:
            raise ValueError("Refusing to overwrite function with a different IAM role")
        lam.update_function_code(FunctionName=fn, ZipFile=code)
        lam.get_waiter("function_updated_v2").wait(FunctionName=fn)
        lam.update_function_configuration(**args)
        lam.get_waiter("function_updated_v2").wait(FunctionName=fn)
    if name != "Api":
        lam.put_function_event_invoke_config(FunctionName=fn, MaximumRetryAttempts=0, MaximumEventAgeInSeconds=120)


def schedules(session, out, active):
    scheduler = session.client("scheduler")
    lam = session.client("lambda")
    for name in ("Poll", "Dispatch"):
        fn = function(name)
        arn = lam.get_function_configuration(FunctionName=fn)["FunctionArn"]
        frequency = "cron(0/10 * * * ? *)" if name == "Poll" else "rate(1 minute)"
        args = dict(Name=fn, ScheduleExpression=frequency, ScheduleExpressionTimezone="UTC",
                    State="ENABLED" if active else "DISABLED", FlexibleTimeWindow={"Mode": "OFF"},
                    Target=dict(Arn=arn, RoleArn=out["Scheduler"],
                                Input=json.dumps({"scheduledTime": "<aws.scheduler.scheduled-time>"}),
                                RetryPolicy=dict(MaximumEventAgeInSeconds=120, MaximumRetryAttempts=1)))
        try:
            current = scheduler.get_schedule(Name=fn)
        except scheduler.exceptions.ResourceNotFoundException:
            scheduler.create_schedule(**args)
        else:
            if current["Target"]["Arn"] != arn:
                raise ValueError("Schedule already points to a different target")
            scheduler.update_schedule(**args)
    monitor = session.client("cloudwatch")
    alarm = f"{PREFIX}-heartbeat"
    if active:
        monitor.put_metric_alarm(AlarmName=alarm, Namespace="ReSpool", MetricName="SuccessfulFamilies",
            Statistic="Sum", Period=600, EvaluationPeriods=2, ComparisonOperator="LessThanThreshold",
            Threshold=1, TreatMissingData="breaching", AlarmActions=[out["Alerts"]])
    else:
        monitor.delete_alarms(AlarmNames=[alarm])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=["check", "provision", "deploy", "start", "stop", "invite", "purge-user"],
                        nargs="?", default="check")
    parser.add_argument("--account")
    parser.add_argument("--email")
    parser.add_argument("--sub")
    parser.add_argument("--firebase-project")
    parser.add_argument("--pause-ms", type=int, default=1000)
    args = parser.parse_args()
    if args.command in ("check", "deploy"):
        try:
            code = package(DIST / "respool.zip")
            dispatch = package(DIST / "respool-dispatch.zip", WIF)
        except (OSError, KeyError, ValueError, zipfile.BadZipFile) as error:
            parser.error(f"{error}. Check infra/local/google-wif.json and run ./gradlew :server:lambdaZip")
        if GOOGLE_SERVICES.exists():
            try:
                verify_firebase(json.loads(GOOGLE_SERVICES.read_text()), args.firebase_project)
            except ValueError as error:
                parser.error(str(error))
            print("Firebase Android configuration checked locally.")
        else:
            print("No app/google-services.json yet. Add it before building the push-enabled app.")
        if not 1000 <= args.pause_ms <= 10000:
            parser.error("--pause-ms must be between 1000 and 10000")
        print(f"Lambda ZIPs {len(code)} and {len(dispatch)} bytes, {sum(c['enabled'] for c in FAMILIES.values())} active families")
    if args.command == "check":
        print("Offline check only. No AWS calls.")
        return
    if not args.account or not re.fullmatch(r"[0-9]{12}", args.account):
        parser.error("--account is required")
    if args.command in ("provision", "deploy", "invite") and not args.email:
        parser.error("--email is required")
    if args.command == "deploy" and not args.firebase_project:
        parser.error("--firebase-project is required")
    import boto3
    session = boto3.Session(region_name=REGION)
    if session.client("sts").get_caller_identity()["Account"] != args.account:
        raise ValueError("Wrong AWS account")
    cfn = session.client("cloudformation")
    if args.command == "provision":
        out = provision(cfn, args.email)
        print("Dispatch role for Workload Identity Federation:", out["DispatchRole"])
        return
    if args.command != "deploy":
        out = outputs(cfn)
        if args.command in ("start", "stop"):
            schedules(session, out, args.command == "start")
        elif args.command == "invite":
            session.client("cognito-idp").admin_create_user(UserPoolId=out["UserPool"],
                Username=args.email, DesiredDeliveryMediums=["EMAIL"],
                UserAttributes=[dict(Name="email", Value=args.email)])
        elif args.command == "purge-user":
            if not args.sub or not re.fullmatch("[a-f0-9-]{36}", args.sub):
                parser.error("--sub must be a Cognito sub")
            from boto3.dynamodb.conditions import Key
            idp = session.client("cognito-idp")
            idp.admin_disable_user(UserPoolId=out["UserPool"], Username=args.sub)
            table = session.resource("dynamodb").Table(TABLE)
            table.delete_item(Key=dict(pk="USERS", sk=args.sub))
            table.delete_item(Key=dict(pk="RUN", sk="groups#" + args.sub))
            for device in table.query(KeyConditionExpression=Key("pk").eq("DEV#" + args.sub),
                                      ConsistentRead=True)["Items"]:
                import gzip
                data = json.loads(gzip.decompress(bytes(device["body"])))
                table.delete_item(Key=dict(pk="BINDING", sk=data["registration"]["fid"]))
                table.delete_item(Key=dict(pk=device["pk"], sk=device["sk"]))
            idp.admin_delete_user(UserPoolId=out["UserPool"], Username=args.sub)
        return
    out = provision(cfn, args.email)
    seed(session.resource("dynamodb").Table(TABLE))
    lam = session.client("lambda")
    config = dict(region=REGION, pool=out["UserPool"], identityPool=out["Identities"],
                  clientId=out["Client"], login=out["Login"])
    push = {"FIREBASE_PROJECT": args.firebase_project,
            "GOOGLE_APPLICATION_CREDENTIALS": "/var/task/google-wif.json"}
    envs = {"Dispatch": push, "Poll": {"PAUSE_MS": str(args.pause_ms)},
            "Api": {"ISSUER": f"https://cognito-idp.{REGION}.amazonaws.com/{out['UserPool']}",
                    "CLIENT_ID": out["Client"]}}
    for name in FUNCTIONS:
        install(lam, name, dispatch if name == "Dispatch" else code, envs[name], out[name + "Role"])
    try:
        url = lam.update_function_url_config(FunctionName=function("Api"), AuthType="AWS_IAM")
    except lam.exceptions.ResourceNotFoundException:
        url = lam.create_function_url_config(FunctionName=function("Api"), AuthType="AWS_IAM")
    config["url"] = url["FunctionUrl"]
    schedules(session, out, False)
    ASSET.parent.mkdir(parents=True, exist_ok=True)
    ASSET.write_text(json.dumps(config, indent=2) + "\n")
    print("Schedules disabled. Android configuration written to", ASSET)
    print("Dispatch role for Workload Identity Federation:", out["DispatchRole"])


if __name__ == "__main__":
    main()
