"""Build the CloudFormation template locally. Function ZIPs go directly to Lambda."""
import json

REGION = "eu-central-1"
PREFIX = "filament-tracker"
FUNCTIONS = {"Poll": 90, "Dispatch": 45, "Api": 30}
PARAMETER = "/filament-tracker/fcm"
TABLE = PREFIX


def ref(name):
    return {"Ref": name}


def arn(resource):
    return {"Fn::GetAtt": [resource, "Arn"]}


def sub(pattern):
    return {"Fn::Sub": pattern}


def allow(actions, resource, condition=None):
    entry = dict(Effect="Allow", Action=actions, Resource=resource)
    if condition:
        entry["Condition"] = condition
    return entry


def role(principal, statements, condition=None):
    trust = {"Effect": "Allow", "Principal": principal,
             "Action": "sts:AssumeRoleWithWebIdentity" if "Federated" in principal else "sts:AssumeRole"}
    if condition:
        trust["Condition"] = condition
    return dict(AssumeRolePolicyDocument=dict(Version="2012-10-17", Statement=[trust]),
                Policies=[dict(PolicyName="Tracker", PolicyDocument=dict(Version="2012-10-17", Statement=statements))])


def function(name):
    return f"{PREFIX}-{name.lower()}"


def function_arn(name):
    return sub("arn:aws:lambda:${AWS::Region}:${AWS::AccountId}:function:" + function(name))


def template():
    resources = {}
    outputs = {}

    def add(name, kind, **properties):
        resources[name] = dict(Type="AWS::" + kind, Properties=properties)

    def output(name, value):
        outputs[name] = {"Value": value}

    add("Data", "DynamoDB::Table", TableName=TABLE, BillingMode="PROVISIONED",
        TableClass="STANDARD", DeletionProtectionEnabled=True,
        ProvisionedThroughput=dict(ReadCapacityUnits=20, WriteCapacityUnits=20),
        AttributeDefinitions=[dict(AttributeName=k, AttributeType="S") for k in ("pk", "sk")],
        KeySchema=[dict(AttributeName="pk", KeyType="HASH"), dict(AttributeName="sk", KeyType="RANGE")],
        TimeToLiveSpecification=dict(AttributeName="expiresAt", Enabled=True))
    resources["Data"].update(DeletionPolicy="Retain", UpdateReplacePolicy="Retain")
    add("Users", "Cognito::UserPool", UserPoolName=PREFIX, UserPoolTier="ESSENTIALS",
        UsernameAttributes=["email"], AutoVerifiedAttributes=["email"],
        AccountRecoverySetting={"RecoveryMechanisms": [dict(Name="verified_email", Priority=1)]},
        AdminCreateUserConfig={"AllowAdminCreateUserOnly": True}, MfaConfiguration="OFF",
        DeletionProtection="ACTIVE")
    resources["Users"].update(DeletionPolicy="Retain", UpdateReplacePolicy="Retain")
    add("Android", "Cognito::UserPoolClient", ClientName="Android", UserPoolId=ref("Users"),
        GenerateSecret=False, AllowedOAuthFlowsUserPoolClient=True, AllowedOAuthFlows=["code"],
        AllowedOAuthScopes=["openid", "email"], SupportedIdentityProviders=["COGNITO"],
        CallbackURLs=["de.filamenttracker:/callback"], PreventUserExistenceErrors="ENABLED",
        AccessTokenValidity=1, IdTokenValidity=1, RefreshTokenValidity=30,
        EnableTokenRevocation=True)
    domain = sub(PREFIX + "-${AWS::AccountId}")
    add("Domain", "Cognito::UserPoolDomain", Domain=domain, UserPoolId=ref("Users"),
        ManagedLoginVersion=2)
    add("Branding", "Cognito::ManagedLoginBranding", UserPoolId=ref("Users"),
        ClientId=ref("Android"), UseCognitoProvidedValues=True)
    resources["Branding"]["DependsOn"] = "Domain"
    add("Identities", "Cognito::IdentityPool", AllowUnauthenticatedIdentities=False,
        CognitoIdentityProviders=[dict(ClientId=ref("Android"),
            ProviderName={"Fn::GetAtt": ["Users", "ProviderName"]}, ServerSideTokenCheck=True)])
    add("Phone", "IAM::Role", **role({"Federated": "cognito-identity.amazonaws.com"}, [
        allow("lambda:InvokeFunctionUrl", function_arn("Api"),
              {"StringEquals": {"lambda:FunctionUrlAuthType": "AWS_IAM"}}),
        allow("lambda:InvokeFunction", function_arn("Api"),
              {"Bool": {"lambda:InvokedViaFunctionUrl": "true"}})
    ], {"StringEquals": {"cognito-identity.amazonaws.com:aud": ref("Identities")},
        "ForAnyValue:StringLike": {"cognito-identity.amazonaws.com:amr": "authenticated"}}))
    add("Attachment", "Cognito::IdentityPoolRoleAttachment", IdentityPoolId=ref("Identities"),
        Roles={"authenticated": arn("Phone")})
    output("UserPool", ref("Users"))
    output("Client", ref("Android"))
    output("Identities", ref("Identities"))
    output("Login", sub("https://" + PREFIX + "-${AWS::AccountId}.auth.${AWS::Region}.amazoncognito.com"))

    readers = {
        "Poll": ["FAMILY_CONFIG", "HEAD_INDEX", "USERS", "F#*", "CATALOG", "RUN"],
        "Api": ["FAMILY_CONFIG", "HEAD_INDEX", "USERS", "F#*", "CATALOG", "DEV#*", "BINDING", "REQUEST"],
        "Dispatch": ["FAMILY_CONFIG", "OUT", "USERS", "F#*", "DEV#*", "BINDING"],
    }
    writers = {
        "Poll": ["RUN", "HEAD_INDEX", "F#*", "CATALOG", "OUT"],
        "Api": ["USERS", "DEV#*", "BINDING", "REQUEST"],
        "Dispatch": ["OUT", "DEV#*", "BINDING"],
    }
    for name in FUNCTIONS:
        add(name + "Log", "Logs::LogGroup", LogGroupName="/aws/lambda/" + function(name),
            RetentionInDays=14)
        policies = [allow(["logs:CreateLogStream", "logs:PutLogEvents"], arn(name + "Log"))]
        for actions, partitions in [(["dynamodb:GetItem", "dynamodb:Query"], readers[name]),
                                    (["dynamodb:PutItem", "dynamodb:DeleteItem"], writers[name])]:
            policies.append(allow(actions, arn("Data"), {
                "ForAllValues:StringLike": {"dynamodb:LeadingKeys": partitions},
                "Null": {"dynamodb:LeadingKeys": "false"}}))
        if name == "Dispatch":
            policies.append(allow("ssm:GetParameter", sub(
                "arn:aws:ssm:${AWS::Region}:${AWS::AccountId}:parameter" + PARAMETER)))
        add(name + "Role", "IAM::Role", **role({"Service": "lambda.amazonaws.com"}, policies))
        output(name + "Role", arn(name + "Role"))

    add("Scheduler", "IAM::Role", **role({"Service": "scheduler.amazonaws.com"},
        [allow("lambda:InvokeFunction", [function_arn(f) for f in ("Poll", "Dispatch")])],
        {"StringEquals": {"aws:SourceAccount": ref("AWS::AccountId")}}))
    output("Scheduler", arn("Scheduler"))

    add("Alerts", "SNS::Topic", Subscription=[dict(Protocol="email", Endpoint=ref("Email"))])
    add("SuccessfulPollFilter", "Logs::MetricFilter", LogGroupName=ref("PollLog"),
        FilterPattern="{ $.done = * }",
        MetricTransformations=[dict(MetricNamespace="FilamentTracker",
                                    MetricName="SuccessfulFamilies", MetricValue="$.done")])
    for name in FUNCTIONS:
        add(name + "Errors", "CloudWatch::Alarm", Namespace="AWS/Lambda", MetricName="Errors",
            Dimensions=[dict(Name="FunctionName", Value=function(name))],
            Statistic="Sum", Period=600, EvaluationPeriods=1, Threshold=1,
            ComparisonOperator="GreaterThanOrEqualToThreshold", TreatMissingData="notBreaching",
            AlarmActions=[ref("Alerts")])
    for name, field, threshold in [("Poll", "repeatedErrors", 1), ("Poll", "skipped", 1),
                                    ("Dispatch", "errors", 1), ("Dispatch", "pending", 5)]:
        metric = name + field.capitalize()
        add(metric + "Filter", "Logs::MetricFilter", LogGroupName=ref(name + "Log"),
            FilterPattern="{ $." + field + " = * }",
            MetricTransformations=[dict(MetricNamespace="FilamentTracker", MetricName=metric, MetricValue="$." + field)])
        add(metric + "Alarm", "CloudWatch::Alarm", Namespace="FilamentTracker", MetricName=metric,
            Statistic="Maximum", Period=600, EvaluationPeriods=1, Threshold=threshold,
            ComparisonOperator="GreaterThanOrEqualToThreshold", TreatMissingData="notBreaching",
            AlarmActions=[ref("Alerts")])
    add("Throttled", "CloudWatch::Alarm", Namespace="AWS/DynamoDB", MetricName="WriteThrottleEvents",
        Dimensions=[dict(Name="TableName", Value=ref("Data"))], Statistic="Sum", Period=600,
        EvaluationPeriods=1, Threshold=3, ComparisonOperator="GreaterThanOrEqualToThreshold",
        TreatMissingData="notBreaching", AlarmActions=[ref("Alerts")])
    add("CostWarning", "Budgets::Budget",
        Budget=dict(BudgetName=PREFIX, BudgetType="COST", TimeUnit="MONTHLY",
                    BudgetLimit=dict(Amount=1, Unit="USD")),
        NotificationsWithSubscribers=[dict(Notification=dict(NotificationType="ACTUAL",
             ComparisonOperator="GREATER_THAN", Threshold=0.1, ThresholdType="ABSOLUTE_VALUE"),
             Subscribers=[dict(SubscriptionType="EMAIL", Address=ref("Email"))])])
    output("Alerts", ref("Alerts"))
    return dict(AWSTemplateFormatVersion="2010-09-09", Parameters={"Email": {"Type": "String"}},
                Resources=resources, Outputs=outputs)


if __name__ == "__main__":
    print(json.dumps(template(), indent=2))
