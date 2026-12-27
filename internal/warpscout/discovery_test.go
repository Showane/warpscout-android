package warpscout

import (
	"net/netip"
	"testing"
)

func TestPortProbeTasksPortMajor(t *testing.T) {
	ips := []netip.Addr{
		netip.MustParseAddr("162.159.192.1"),
		netip.MustParseAddr("162.159.193.1"),
		netip.MustParseAddr("162.159.195.1"),
	}
	ports := []int{2408, 500, 1701, 4500}
	tasks := portProbeTasks(ips, ports)
	if len(tasks) != len(ips)*len(ports) {
		t.Fatalf("tasks = %d, want %d", len(tasks), len(ips)*len(ports))
	}
	// First round covers every address on the first port, so a reachable
	// port is discovered without waiting out a dead address's port list.
	for i, ip := range ips {
		if tasks[i].port != ports[0] || tasks[i].ip != ip {
			t.Fatalf("task %d = %v, want %s:%d", i, tasks[i], ip, ports[0])
		}
	}
	seen := make(map[portProbeTask]bool)
	for _, task := range tasks {
		if seen[task] {
			t.Fatalf("duplicate task %v", task)
		}
		seen[task] = true
	}
}
