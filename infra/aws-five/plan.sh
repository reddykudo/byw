#!/usr/bin/env bash
# Creates an unexecuted change set only when the operator runs this script.
set -euo pipefail
cd "$(dirname "$0")"
: "${AWS_REGION:?}" "${APP_AMI:?}" "${DB_AMI:?}" "${EXPECTED_ACCOUNT:?}"
[[ "$(aws sts get-caller-identity --query Account --output text)" == "$EXPECTED_ACCOUNT" ]]
export AWS_DEFAULT_REGION="$AWS_REGION"
edge=$(aws ssm get-parameter --name /aws/service/canonical/ubuntu/server/24.04/stable/current/amd64/hvm/ebs-gp3/ami-id --query Parameter.Value --output text)
zones=$(aws ec2 describe-availability-zones --filters Name=state,Values=available Name=zone-type,Values=availability-zone --query 'sort(AvailabilityZones[].ZoneName)' --output text)
read -r az1 az2 rest <<<"$zones"
test -n "$az2"
aws ec2 describe-images --image-ids "$edge" "$APP_AMI" "$DB_AMI" --query 'Images[].[ImageId,OwnerId,Name,Architecture,RootDeviceName,BlockDeviceMappings[0].Ebs.VolumeSize]' --output table
template=$(mktemp)
trap 'rm -f "$template"' EXIT
python3 stack.py >"$template"
aws cloudformation validate-template --template-body "file://$template"
aws cloudformation create-change-set --stack-name byw-five --change-set-name review-five \
  --change-set-type CREATE --capabilities CAPABILITY_IAM --template-body "file://$template" \
  --parameters ParameterKey=ZoneA,ParameterValue="$az1" ParameterKey=ZoneB,ParameterValue="$az2" \
  ParameterKey=EdgeImage,ParameterValue="$edge" ParameterKey=AppImage,ParameterValue="$APP_AMI" \
  ParameterKey=DatabaseImage,ParameterValue="$DB_AMI" ParameterKey=DiskGiB,ParameterValue="${DISK_GIB:-12}"
aws cloudformation wait change-set-create-complete --stack-name byw-five --change-set-name review-five
aws cloudformation describe-change-set --stack-name byw-five --change-set-name review-five --query 'Changes[].ResourceChange.[Action,LogicalResourceId,ResourceType]' --output table
