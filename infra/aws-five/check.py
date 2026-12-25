"""Offline invariants for the generated sandbox stack."""
import json
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parent
template = json.loads(subprocess.check_output([sys.executable, str(root / "stack.py")]))
resources = template["Resources"]


def items(kind):
    return {name: item["Properties"] for name, item in resources.items()
            if item["Type"] == "AWS::EC2::" + kind}


assert not items("NatGateway") and not items("VPCEndpoint") and not items("EIP")
assert len(items("Subnet")) == 3 and len(items("Instance")) == 5
assert len(items("Route")) == 1
assert items("Route")["DefaultRoute"]["RouteTableId"]["Ref"] == "PublicRoutes"
for name, node in items("Instance").items():
    assert node["MetadataOptions"]["HttpTokens"] == "required"
    assert node["NetworkInterfaces"][0]["AssociatePublicIpAddress"] == (name == "Edge")
    assert node["BlockDeviceMappings"][0]["Ebs"]["Encrypted"]
    data = node["UserData"]["Fn::Base64"]["Fn::Sub"].replace("${AWS::Region}", "ap-southeast-2")
    assert "@NODE@" not in data and "@STREAM@" not in data
    subprocess.run(["bash", "-n"], input=data, text=True, check=True)

rules = items("SecurityGroupIngress").values()
assert all("SourceSecurityGroupId" in rule and rule["FromPort"] == rule["ToPort"] for rule in rules)
assert {(r["SourceSecurityGroupId"]["Ref"], r["GroupId"]["Ref"], r["FromPort"]) for r in rules} == {
    ("EdgeSG", "ContributorSG", 8081), ("EdgeSG", "OrderSG", 8082),
    ("EdgeSG", "PaymentSG", 8083), ("AppsSG", "DatabaseSG", 5432),
    ("AppsSG", "EdgeSG", 9443), ("AppsSG", "EdgeSG", 443), ("DatabaseSG", "EdgeSG", 443)
}
for rule in items("SecurityGroupEgress").values():
    if "CidrIp" in rule:
        assert rule["GroupId"]["Ref"] == "EdgeSG"
        assert rule["FromPort"] in (80, 443) or (rule["FromPort"] == 7844 and rule["CidrIp"].endswith("/32"))
for file in root.glob("*.sh"):
    subprocess.run(["bash", "-n", str(file)], check=True)
print("PASS: five nodes, private routing, SG policy, bootstrap and shell syntax")

tunnel = (root / "tunnel.yml").read_text()
assert tunnel.count("hostname:") == 1 and "hostname: contributor.arsr.shop" in tunnel
assert "http://127.0.0.1:8180" in tunnel and tunnel.strip().endswith("http_status:404")
assert '10.0.11.12:graph.facebook.com' in (root / "stream.conf").read_text()
assert '10.0.12.13:api.razorpay.com' in (root / "stream.conf").read_text()
assert "SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES=10.0.1.10/32" in (root / "install-app.sh").read_text()
assert "/api/v1/contributors/me/profile" in (root / "contributor.inc").read_text()
assert "/images/contributors/" in (root / "contributor.inc").read_text()
print("PASS: single gateway, public profile images and scoped provider routes")
