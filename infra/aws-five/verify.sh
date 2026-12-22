#!/usr/bin/env bash
# Read-only control-plane checks. Run from the admin workstation.
set -euo pipefail
: "${AWS_REGION:?}"
vpc=$(aws cloudformation describe-stacks --stack-name byw-five --query "Stacks[0].Outputs[?OutputKey=='VpcId'].OutputValue" --output text)
[[ "$vpc" == vpc-* ]]
filter="Name=vpc-id,Values=$vpc"
aws ec2 describe-instances --filters "$filter" Name=instance-state-name,Values=running --query 'Reservations[].Instances[].[InstanceId,PrivateIpAddress,PublicIpAddress,Placement.AvailabilityZone,MetadataOptions.HttpTokens]' --output table
aws ec2 describe-route-tables --filters "$filter" --query 'RouteTables[].[Associations[].SubnetId,Routes[].[DestinationCidrBlock,GatewayId]]'
aws ec2 describe-security-groups --filters "$filter" --query 'SecurityGroups[].[GroupId,Tags,IpPermissions,IpPermissionsEgress]'
aws ec2 describe-nat-gateways --filter "$filter" --query 'NatGateways[].NatGatewayId'
aws ec2 describe-vpc-endpoints --filters "$filter" --query 'VpcEndpoints[].VpcEndpointId'
ids=$(aws ec2 describe-instances --filters "$filter" Name=instance-state-name,Values=running --query 'Reservations[].Instances[].InstanceId' --output text | tr '\t' ',')
test -n "$ids"
aws ssm describe-instance-information --filters "Key=InstanceIds,Values=$ids" --query 'InstanceInformationList[].[InstanceId,PingStatus,AgentVersion]' --output table
