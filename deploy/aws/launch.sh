#!/bin/bash
# Creates one EC2 server running Infralio. Needs a signed-in AWS CLI (aws login).
# Usage: AWS_REGION=ap-south-1 bash launch.sh
set -euo pipefail
cd "$(dirname "$0")"
export MSYS_NO_PATHCONV=1 AWS_PAGER=""
export AWS_REGION="${AWS_REGION:-ap-south-1}"
TYPE="${INSTANCE_TYPE:-c7i-flex.large}"
NAME=infralio-demo
KEY="$HOME/.ssh/$NAME.pem"

EXISTING=$(aws ec2 describe-instances --filters "Name=tag:Name,Values=$NAME" \
  "Name=instance-state-name,Values=pending,running,stopping,stopped" \
  --query 'Reservations[].Instances[].InstanceId' --output text)
[ -z "$EXISTING" ] || { echo "Already exists: $EXISTING"; exit 1; }

AMI=$(aws ssm get-parameter --name /aws/service/canonical/ubuntu/server/24.04/stable/current/amd64/hvm/ebs-gp3/ami-id \
  --query Parameter.Value --output text)
VPC=$(aws ec2 describe-vpcs --filters Name=is-default,Values=true --query 'Vpcs[0].VpcId' --output text)
AZ=$(aws ec2 describe-instance-type-offerings --location-type availability-zone \
  --filters "Name=instance-type,Values=$TYPE" --query 'InstanceTypeOfferings[0].Location' --output text)
SUBNET=$(aws ec2 describe-subnets --filters "Name=vpc-id,Values=$VPC" "Name=availability-zone,Values=$AZ" \
  Name=default-for-az,Values=true --query 'Subnets[0].SubnetId' --output text)
for v in "$AMI" "$VPC" "$AZ" "$SUBNET"; do
  [ -n "$v" ] && [ "$v" != None ] || { echo "Missing AMI, default VPC, or $TYPE in $AWS_REGION"; exit 1; }
done

if [ ! -f "$KEY" ]; then
  mkdir -p "$HOME/.ssh"
  (umask 077; aws ec2 create-key-pair --key-name "$NAME" --key-type ed25519 \
    --query KeyMaterial --output text | tr -d '\r' > "$KEY")
fi

SG=$(aws ec2 describe-security-groups --filters "Name=group-name,Values=$NAME" "Name=vpc-id,Values=$VPC" \
  --query 'SecurityGroups[0].GroupId' --output text)
if [ "$SG" = None ]; then
  SG=$(aws ec2 create-security-group --group-name "$NAME" --description "Infralio demo" --vpc-id "$VPC" \
    --query GroupId --output text)
  MYIP=$(curl -fsS https://checkip.amazonaws.com | tr -d '\r\n')
  for p in 80 443; do
    aws ec2 authorize-security-group-ingress --group-id "$SG" --protocol tcp --port $p --cidr 0.0.0.0/0 > /dev/null
  done
  # SSH only from the machine that ran this script.
  aws ec2 authorize-security-group-ingress --group-id "$SG" --protocol tcp --port 22 --cidr "$MYIP/32" > /dev/null
fi

ID=$(aws ec2 run-instances --image-id "$AMI" --instance-type "$TYPE" --key-name "$NAME" \
  --subnet-id "$SUBNET" --security-group-ids "$SG" --associate-public-ip-address \
  --metadata-options HttpTokens=required,HttpPutResponseHopLimit=1 \
  --block-device-mappings 'DeviceName=/dev/sda1,Ebs={VolumeSize=30,VolumeType=gp3,Encrypted=true}' \
  --tag-specifications "ResourceType=instance,Tags=[{Key=Name,Value=$NAME}]" \
  --user-data file://bootstrap.sh --query 'Instances[0].InstanceId' --output text)
aws ec2 wait instance-running --instance-ids "$ID"
IP=$(aws ec2 describe-instances --instance-ids "$ID" --query 'Reservations[0].Instances[0].PublicIpAddress' --output text)
echo "Instance: $ID ($AWS_REGION)"
echo "URL (after the first build): https://${IP//./-}.sslip.io"
echo "Logs: ssh -i $KEY ubuntu@$IP tail -f /var/log/infralio-bootstrap.log"
