namespace {
int hidden = 40;
struct Point { static int count; int x; int twice(); };
}

int Point::count = 0;
int Point::twice() { return 2 * x; }

namespace outer {
namespace {
struct In {
    static int s;
    int get();
    struct Deep { int d(); };
};
int inner = 4;
namespace named { int x = 3; int y(); }
}
int In::s = 1;
int In::get() { return s; }
int In::Deep::d() { return 2; }
int named::y() { return x; }
int sum() { In i; In::Deep d; using named::x; namespace alias = named; return i.get() + d.d() + named::y() + alias::x + x + outer::inner; }
}
int main() { Point p; p.x = hidden; return outer::sum() == 16 && p.twice() == 80 ? Point::count : 1; }
