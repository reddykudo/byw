"""Render a CloudFormation template locally. No SDK, credentials or AWS calls."""
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent
resources = {}
outputs = {}


def ref(name):
    return {"Ref": name}


def add(name, kind, **props):
    resources[name] = {"Type": "AWS::" + kind, "Properties": props}
    return ref(name)


vpc = add("Network", "EC2::VPC", CidrBlock="10.0.0.0/16",
          EnableDnsSupport=True, EnableDnsHostnames=True)
igw = add("Internet", "EC2::InternetGateway", Tags=[{"Key": "Name", "Value": "byw-igw"}])
add("Attach", "EC2::VPCGatewayAttachment", VpcId=vpc, InternetGatewayId=igw)
public = add("PublicRoutes", "EC2::RouteTable", VpcId=vpc)
private = add("PrivateRoutes", "EC2::RouteTable", VpcId=vpc)
add("DefaultRoute", "EC2::Route", RouteTableId=public,
    DestinationCidrBlock="0.0.0.0/0", GatewayId=igw)
resources["DefaultRoute"]["DependsOn"] = "Attach"
for name, octet, zone in [("Public", 1, "ZoneA"), ("PrivateA", 11, "ZoneA"), ("PrivateB", 12, "ZoneB")]:
    subnet = add(name, "EC2::Subnet", VpcId=vpc, CidrBlock=f"10.0.{octet}.0/24",
                 AvailabilityZone=ref(zone), MapPublicIpOnLaunch=False)
    add(name + "RoutesLink", "EC2::SubnetRouteTableAssociation", SubnetId=subnet,
        RouteTableId=public if name == "Public" else private)

# Empty egress lists create default allow-all. A non-routable placeholder suppresses it.
for name, label in [("Edge", "nginx"), ("Apps", "app"), ("Database", "db"),
                    ("Contributor", "contributor"), ("Order", "order"), ("Payment", "payment")]:
    add(name+"SG", "EC2::SecurityGroup", VpcId=vpc, GroupDescription="BYW "+label,
        Tags=[{"Key": "Name", "Value": "sg-"+label}],
        SecurityGroupEgress=[dict(IpProtocol="-1", CidrIp="127.0.0.1/32")])


def connection(source, dest, port):
    rule = dict(IpProtocol="tcp", FromPort=port, ToPort=port)
    key = source+dest+str(port)
    add(key+"Out", "EC2::SecurityGroupEgress", GroupId=ref(source+"SG"),
        DestinationSecurityGroupId=ref(dest+"SG"), **rule)
    add(key+"In", "EC2::SecurityGroupIngress", GroupId=ref(dest+"SG"),
        SourceSecurityGroupId=ref(source+"SG"), **rule)


for service, port in [("Contributor", 8081), ("Order", 8082), ("Payment", 8083)]:
    connection("Edge", service, port)
connection("Apps", "Database", 5432)
connection("Apps", "Edge", 9443)  # private authenticated service APIs
connection("Apps", "Edge", 443)   # TLS pass-through for SSM and Payment
connection("Database", "Edge", 443)
for port in (80, 443):
    add("Web"+str(port), "EC2::SecurityGroupEgress", GroupId=ref("EdgeSG"),
        IpProtocol="tcp", FromPort=port, ToPort=port, CidrIp="0.0.0.0/0")
# Cloudflare global region1/2 endpoints, TCP only with protocol http2.
peers = {192: [167,67,57,107,27,7,227,47,37,77], 200: [13,193,33,233,53,63,113,93,43,23]}
for network, hosts in peers.items():
    for host in hosts:
        add(f"Tunnel{network}Host{host}", "EC2::SecurityGroupEgress", GroupId=ref("EdgeSG"),
            IpProtocol="tcp", FromPort=7844, ToPort=7844, CidrIp=f"198.41.{network}.{host}/32")

role = add("SessionRole", "IAM::Role", AssumeRolePolicyDocument={"Version": "2012-10-17",
           "Statement": [{"Effect": "Allow", "Principal": {"Service": "ec2.amazonaws.com"},
                          "Action": "sts:AssumeRole"}]},
           Policies=[{"PolicyName": "SessionOnly", "PolicyDocument": {"Version": "2012-10-17",
           "Statement": [{"Effect": "Allow", "Resource": "*", "Action": [
               "ssm:UpdateInstanceInformation", "ssmmessages:CreateControlChannel",
               "ssmmessages:CreateDataChannel", "ssmmessages:OpenControlChannel",
               "ssmmessages:OpenDataChannel"]}]}}])
profile = add("SessionProfile", "IAM::InstanceProfile", Roles=[role])
bootstrap = (ROOT/"edge-init.sh").read_text().replace("@STREAM@", (ROOT/"stream.conf").read_text().strip())
nodes = [
    ("Edge", "Public", "10.0.1.10"), ("Contributor", "PrivateA", "10.0.11.11"),
    ("Order", "PrivateA", "10.0.11.12"), ("Payment", "PrivateB", "10.0.12.13"),
    ("Database", "PrivateB", "10.0.12.20")]
for node, subnet, ip in nodes:
    edge = node == "Edge"
    groups = [ref(node+"SG")]
    if not edge and node != "Database":
        groups.append(ref("AppsSG"))
    script = bootstrap if edge else (ROOT/"private-init.sh").read_text().replace("@NODE@", node)
    instance = add(node, "EC2::Instance", ImageId=ref(node+"Image" if edge or node=="Database" else "AppImage"),
        InstanceType=ref("Size"), CreditSpecification={"CPUCredits":"standard"}, IamInstanceProfile=profile,
        MetadataOptions=dict(HttpEndpoint="enabled", HttpTokens="required", HttpPutResponseHopLimit=1),
        NetworkInterfaces=[dict(DeviceIndex="0", SubnetId=ref(subnet), PrivateIpAddress=ip,
                                AssociatePublicIpAddress=edge, GroupSet=groups)],
        BlockDeviceMappings=[{"DeviceName": "/dev/sda1", "Ebs": {
            "VolumeSize": ref("DiskGiB"), "VolumeType": "gp3", "Encrypted": True, "DeleteOnTermination": True}}],
        UserData={"Fn::Base64": {"Fn::Sub": script}},
        Tags=[{"Key":"Name","Value":"byw-"+node.lower()}])
    resources[node]["DependsOn"] = ["DefaultRoute","PublicRoutesLink","Web80","Web443","AppsEdge443In",
        "AppsEdge443Out","DatabaseEdge443In","DatabaseEdge443Out"] if edge else ["Edge",subnet+"RoutesLink"]
    outputs[node+"Id"] = {"Value":instance}
outputs["VpcId"] = {"Value":vpc}
parameters = {key+"Image": {"Type":"AWS::EC2::Image::Id"} for key in ("Edge","App","Database")}
parameters.update({"ZoneA":{"Type":"AWS::EC2::AvailabilityZone::Name"},
                   "ZoneB":{"Type":"AWS::EC2::AvailabilityZone::Name"},
                   "Size":{"Type":"String","Default":"t3.micro","AllowedValues":["t3.micro","t3.small","t3.medium"]},
                   "DiskGiB":{"Type":"Number","Default":12,"MinValue":8}})
print(json.dumps({"AWSTemplateFormatVersion":"2010-09-09","Parameters":parameters,
    "Rules":{"DistinctZones":{"Assertions":[{"Assert":{"Fn::Not":[{"Fn::Equals":[ref("ZoneA"),ref("ZoneB")]}]},
                                            "AssertDescription":"Choose different AZs"}]}},
    "Resources":resources,"Outputs":outputs}, separators=(",", ":")))
