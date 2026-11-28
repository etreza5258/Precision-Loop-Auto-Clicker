#define _GNU_SOURCE
#include <linux/input.h>
#include <linux/uinput.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <fcntl.h>
#include <unistd.h>
#include <time.h>
#include <signal.h>
#include <errno.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sched.h>

static volatile sig_atomic_t running=1;
static int fd=-1, touching=0;
static void stop_signal(int s){(void)s;running=0;}
static int64_t now_ns(void){struct timespec t;if(clock_gettime(CLOCK_BOOTTIME,&t))return -1;return (int64_t)t.tv_sec*1000000000LL+t.tv_nsec;}
static void emit(int type,int code,int value){struct input_event e;memset(&e,0,sizeof(e));e.type=type;e.code=code;e.value=value;(void)write(fd,&e,sizeof(e));}
static void sync_event(void){emit(EV_SYN,SYN_REPORT,0);}
static void release_touch(void){if(fd<0||!touching)return;emit(EV_ABS,ABS_MT_SLOT,0);emit(EV_ABS,ABS_MT_TRACKING_ID,-1);emit(EV_KEY,BTN_TOUCH,0);emit(EV_KEY,BTN_TOOL_FINGER,0);sync_event();touching=0;}
static int wait_until(int64_t target){struct timespec t;t.tv_sec=target/1000000000LL;t.tv_nsec=target%1000000000LL;while(running){int r=clock_nanosleep(CLOCK_BOOTTIME,TIMER_ABSTIME,&t,0);if(r==0)return 0;if(r==EINTR)continue;if(r==EINVAL||r==ENOTSUP)break;return -1;}while(running&&now_ns()<target){}return running?0:-1;}
static int setup_device(void){
 fd=open("/dev/uinput",O_WRONLY);if(fd<0)return -1;
 int ev[]={EV_SYN,EV_KEY,EV_ABS};for(unsigned i=0;i<3;i++)if(ioctl(fd,UI_SET_EVBIT,ev[i])<0)return -1;
 int keys[]={BTN_TOUCH,BTN_TOOL_FINGER};for(unsigned i=0;i<2;i++)if(ioctl(fd,UI_SET_KEYBIT,keys[i])<0)return -1;
 int abs[]={ABS_X,ABS_Y,ABS_MT_SLOT,ABS_MT_TRACKING_ID,ABS_MT_POSITION_X,ABS_MT_POSITION_Y,ABS_MT_TOUCH_MAJOR,ABS_MT_TOUCH_MINOR};
 for(unsigned i=0;i<sizeof(abs)/sizeof(abs[0]);i++)if(ioctl(fd,UI_SET_ABSBIT,abs[i])<0)return -1;
 if(ioctl(fd,UI_SET_PROPBIT,INPUT_PROP_DIRECT)<0)return -1;
 struct uinput_user_dev d;memset(&d,0,sizeof(d));snprintf(d.name,sizeof(d.name),"Precision Loop Touchscreen");
 d.id.bustype=BUS_VIRTUAL;d.id.vendor=0x5258;d.id.product=0x1001;d.id.version=1;
 d.absmin[ABS_X]=0;d.absmax[ABS_X]=539;d.absmin[ABS_Y]=0;d.absmax[ABS_Y]=959;
 d.absmin[ABS_MT_SLOT]=0;d.absmax[ABS_MT_SLOT]=4;d.absmin[ABS_MT_TRACKING_ID]=0;d.absmax[ABS_MT_TRACKING_ID]=65535;
 d.absmin[ABS_MT_POSITION_X]=0;d.absmax[ABS_MT_POSITION_X]=539;d.absmin[ABS_MT_POSITION_Y]=0;d.absmax[ABS_MT_POSITION_Y]=959;
 d.absmin[ABS_MT_TOUCH_MAJOR]=0;d.absmax[ABS_MT_TOUCH_MAJOR]=255;d.absmin[ABS_MT_TOUCH_MINOR]=0;d.absmax[ABS_MT_TOUCH_MINOR]=255;
 if(write(fd,&d,sizeof(d))!=(ssize_t)sizeof(d))return -1;
 if(ioctl(fd,UI_DEV_CREATE)<0)return -1;
 return 0;
}
static int down(int x,int y){emit(EV_ABS,ABS_MT_SLOT,0);emit(EV_ABS,ABS_MT_TRACKING_ID,1);emit(EV_ABS,ABS_MT_POSITION_X,x);emit(EV_ABS,ABS_MT_POSITION_Y,y);emit(EV_ABS,ABS_MT_TOUCH_MAJOR,5);emit(EV_ABS,ABS_MT_TOUCH_MINOR,5);emit(EV_ABS,ABS_X,x);emit(EV_ABS,ABS_Y,y);emit(EV_KEY,BTN_TOUCH,1);emit(EV_KEY,BTN_TOOL_FINGER,1);sync_event();touching=1;return 0;}
static void run_batch(int64_t start,int64_t deadline,int count,int64_t interval,int64_t hold,int x,int y){
 if(count<1||count>1000000||start<0||deadline<=start||interval<0||hold<=0||x<0||x>539||y<0||y>959){puts("ERROR invalid_arguments");puts("DONE");fflush(stdout);return;}
 if((int64_t)(count-1)>0&&interval>(INT64_MAX-start)/(count-1)){puts("ERROR overflow");puts("DONE");fflush(stdout);return;}
 int64_t last=start+(int64_t)(count-1)*interval;
 if(last>=deadline||hold>deadline-last||(count>1&&interval<hold)){puts("ERROR deadline_validation");puts("DONE");fflush(stdout);return;}
 for(int i=0;i<count&&running;i++){
  int64_t target=start+(int64_t)i*interval;
  if(wait_until(target)<0)break;
  int64_t before=now_ns();if(before<0||before>=deadline||hold>deadline-before)break;
  down(x,y);int64_t actual=now_ns();int64_t late=actual-target;
  if(wait_until(target+hold)<0){release_touch();break;}
  release_touch();
  printf("RESULT %d 1 %lld %lld\n",i,(long long)actual,(long long)late);fflush(stdout);
 }
 release_touch();puts("DONE");fflush(stdout);
}
int main(void){
 signal(SIGINT,stop_signal);signal(SIGTERM,stop_signal);setpriority(PRIO_PROCESS,0,-10);
 struct sched_param sp;memset(&sp,0,sizeof(sp));sp.sched_priority=1;(void)sched_setscheduler(0,SCHED_FIFO,&sp);
 if(setup_device()<0){printf("ERROR uinput_%d\n",errno);fflush(stdout);if(fd>=0)close(fd);return 2;}
 usleep(200000);puts("READY");fflush(stdout);
 char line[256];
 while(running&&fgets(line,sizeof(line),stdin)){
  if(!strncmp(line,"RUN ",4)){long long s,d,it,h;int n,x,y;if(sscanf(line+4,"%lld %lld %d %lld %lld %d %d",&s,&d,&n,&it,&h,&x,&y)==7)run_batch(s,d,n,it,h,x,y);else{puts("ERROR parse");puts("DONE");fflush(stdout);}}
  else if(!strncmp(line,"QUIT",4))break;
 }
 release_touch();ioctl(fd,UI_DEV_DESTROY);close(fd);fd=-1;return 0;
}